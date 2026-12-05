package app.metime.core.library

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.metime.core.platform.Clock
import kotlin.time.Instant

/**
 * Reads what it can from a damaged database (research.md R4). Rows are read in `rowid` ranges; a
 * range that fails with SQLite's corruption error is split in half until single bad rows are
 * isolated and skipped. Only corruption errors (and a missing table) are handled; anything else
 * propagates (Constitution XI). Also used by salvage export (US4).
 *
 * When the table itself can't be navigated (for example `max(rowid)` fails because the right-most
 * leaf page is damaged), the reader uses one of the table's indexes, which hold every rowid, to
 * find the bounds and to tell real lost rows from gaps.
 */
internal class TolerantReader(
    private val driver: SqlDriver,
    private val isCorruption: (Throwable) -> Boolean,
    private val clock: Clock,
    private val deadline: Instant,
    private val chunkSize: Long = DEFAULT_CHUNK,
) {
    /**
     * @property unreadableRows rows that exist but couldn't be read.
     * @property unreadRows rows left unread because the time budget ran out.
     * @property complete false when the table couldn't be read at all, so its size is unknown.
     */
    class TableResult(
        val unreadableRows: Int,
        val unreadRows: Int,
        val complete: Boolean,
    )

    var timedOut: Boolean = false
        private set

    /** Best-effort row count, or null when the table can't be counted. */
    fun countRows(table: String): Int? {
        guarded { singleLong("SELECT count(*) FROM $table") }?.let { return it.toInt() }
        val index = readableIndex(table) ?: return null
        return guarded { singleLong("SELECT count(*) FROM $table INDEXED BY $index") }?.toInt()
    }

    /**
     * Reads every readable row of [table]. Columns missing from the damaged file are read as NULL,
     * so a library written by an older version can still be recovered. [read] maps one cursor row
     * (columns in [columns] order) and may return null for a row it can't use. [onRows] receives
     * each successfully read range.
     */
    fun <T : Any> readTable(
        table: String,
        columns: List<String>,
        read: (SqlCursor) -> T?,
        onRows: (List<T?>) -> Unit,
    ): TableResult {
        if (timedOut) return TableResult(0, countRows(table) ?: 0, complete = countRows(table) != null)
        val present = presentColumns(table) ?: return TableResult(0, 0, complete = false)
        val index = readableIndex(table)
        val bounds = rowidBounds(table, index) ?: return TableResult(0, 0, complete = false)
        if (bounds.isEmpty()) return TableResult(0, 0, complete = true)
        val select =
            "SELECT ${columns.joinToString { if (it in present) it else "NULL AS $it" }} FROM $table " +
                "WHERE rowid BETWEEN ? AND ? ORDER BY rowid"
        val pending = ArrayDeque<LongRange>()
        var start = bounds.first
        while (start <= bounds.last) {
            pending.addLast(start..minOf(start + chunkSize - 1, bounds.last))
            start += chunkSize
        }
        var unreadable = 0
        while (pending.isNotEmpty()) {
            val range = pending.removeFirst()
            if (clock.now() >= deadline) {
                timedOut = true
                return TableResult(unreadable, rowsFrom(table, index, range.first, bounds.last), complete = true)
            }
            val rows = guarded { readRange(select, range, read) }
            when {
                rows != null -> onRows(rows)
                range.first == range.last -> if (rowExists(table, index, range.first) != false) unreadable++
                else -> {
                    val mid = range.first + (range.last - range.first) / 2
                    pending.addFirst(mid + 1..range.last)
                    pending.addFirst(range.first..mid)
                }
            }
        }
        return TableResult(unreadable, 0, complete = true)
    }

    /** Whether the file has [table] (false), or null when its schema can't be read. */
    fun hasTable(table: String): Boolean? =
        guarded {
            driver
                .executeQuery(
                    null,
                    "SELECT count(*) FROM sqlite_master WHERE type = 'table' AND name = ?",
                    { cursor ->
                        app.cash.sqldelight.db.QueryResult
                            .Value(if (cursor.next().value) cursor.getLong(0) else null)
                    },
                    1,
                ) { bindString(0, table) }
                .value
        }?.let { it > 0 }

    /** The columns the file actually has, or null when the table is missing or unreadable. */
    private fun presentColumns(table: String): Set<String>? =
        guarded {
            driver
                .executeQuery(null, "PRAGMA table_info($table)", { cursor ->
                    val names = mutableSetOf<String>()
                    while (cursor.next().value) cursor.getString(1)?.let { names += it }
                    QueryResult.Value(names)
                }, 0)
                .value
                .takeIf { it.isNotEmpty() }
        }

    /**
     * The first of [table]'s full indexes that can be read, or null. Partial indexes (with a WHERE
     * clause) are skipped: they don't hold every row.
     */
    private fun readableIndex(table: String): String? {
        val names =
            guarded {
                driver
                    .executeQuery(null, "PRAGMA index_list($table)", { cursor ->
                        val out = mutableListOf<String>()
                        // index_list columns: seq, name, unique, origin, partial.
                        while (cursor.next().value) {
                            if (cursor.getLong(PARTIAL_COLUMN) == 0L) cursor.getString(1)?.let { out += it }
                        }
                        QueryResult.Value(out)
                    }, 0)
                    .value
            } ?: return null
        return names.firstOrNull { name ->
            guarded { singleLong("SELECT count(*) FROM $table INDEXED BY $name") } !=
                null
        }
    }

    /** Smallest to largest rowid, from the table or else from [index]; empty for an empty table; null if unknown. */
    private fun rowidBounds(
        table: String,
        index: String?,
    ): LongRange? {
        val sources = listOf("$table") + listOfNotNull(index?.let { "$table INDEXED BY $it" })
        for (source in sources) {
            val bounds =
                guarded {
                    driver
                        .executeQuery(null, "SELECT min(rowid), max(rowid) FROM $source", { cursor ->
                            cursor.next()
                            QueryResult.Value(cursor.getLong(0) to cursor.getLong(1))
                        }, 0)
                        .value
                } ?: continue
            val (low, high) = bounds
            return if (low == null || high == null) LongRange.EMPTY else low..high
        }
        return null
    }

    /** Whether a row with [rowid] exists, according to [index]; null when that can't be told. */
    private fun rowExists(
        table: String,
        index: String?,
        rowid: Long,
    ): Boolean? {
        if (index == null) return null
        return guarded {
            driver
                .executeQuery(
                    null,
                    "SELECT count(*) FROM $table INDEXED BY $index WHERE rowid = ?",
                    { cursor -> QueryResult.Value(cursor.next().value && (cursor.getLong(0) ?: 0) > 0) },
                    1,
                ) { bindLong(0, rowid) }
                .value
        }
    }

    /** Rows with rowid in [from]..[to], counted from the table, else the index, else the span. */
    private fun rowsFrom(
        table: String,
        index: String?,
        from: Long,
        to: Long,
    ): Int {
        val sources = listOf(table) + listOfNotNull(index?.let { "$table INDEXED BY $it" })
        for (source in sources) {
            val count =
                guarded {
                    driver
                        .executeQuery(
                            null,
                            "SELECT count(*) FROM $source WHERE rowid BETWEEN ? AND ?",
                            { cursor -> QueryResult.Value(if (cursor.next().value) cursor.getLong(0) else null) },
                            2,
                        ) {
                            bindLong(0, from)
                            bindLong(1, to)
                        }.value
                }
            if (count != null) return count.toInt()
        }
        return (to - from + 1).toInt()
    }

    private fun <T : Any> readRange(
        select: String,
        range: LongRange,
        read: (SqlCursor) -> T?,
    ): List<T?> =
        driver
            .executeQuery(
                null,
                select,
                { cursor ->
                    val rows = mutableListOf<T?>()
                    while (cursor.next().value) rows += read(cursor)
                    QueryResult.Value(rows)
                },
                2,
            ) {
                bindLong(0, range.first)
                bindLong(1, range.last)
            }.value

    private fun singleLong(sql: String): Long? =
        driver
            .executeQuery(
                null,
                sql,
                { cursor -> QueryResult.Value(if (cursor.next().value) cursor.getLong(0) else null) },
                0,
            ).value

    /**
     * Runs [block], turning SQLite corruption, a missing table and an unusable index into null.
     * Every other error is rethrown unchanged.
     */
    @Suppress("TooGenericExceptionCaught") // Rethrows everything except the named SQLite conditions.
    private inline fun <R> guarded(block: () -> R?): R? =
        try {
            block()
        } catch (error: Exception) {
            if (isCorruption(error) || error.isMissingTableOrIndex()) null else throw error
        }

    private fun Throwable.isMissingTableOrIndex(): Boolean =
        generateSequence(this) { it.cause }.take(MAX_CAUSES).any {
            val message = it.message.orEmpty()
            message.contains("no such table") ||
                message.contains("no such index") ||
                message.contains("no query solution")
        }

    companion object {
        const val DEFAULT_CHUNK = 500L
        private const val PARTIAL_COLUMN = 4
        private const val MAX_CAUSES = 10
    }
}
