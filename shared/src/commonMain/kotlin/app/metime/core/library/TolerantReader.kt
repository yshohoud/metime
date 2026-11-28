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
 */
internal class TolerantReader(
    private val driver: SqlDriver,
    private val isCorruption: (Throwable) -> Boolean,
    private val clock: Clock,
    private val deadline: Instant,
    private val chunkSize: Long = DEFAULT_CHUNK,
) {
    class TableResult(
        val unreadableRows: Int,
        val timedOut: Boolean,
    )

    var timedOut: Boolean = false
        private set

    /** Best-effort row count, or null when the table can't be counted. */
    fun countRows(table: String): Int? =
        guarded(onCorruption = { null }) { singleLong("SELECT count(*) FROM $table")?.toInt() }

    /**
     * Reads every readable row of [table]. [read] maps one cursor row (columns in [columns] order);
     * it may return null for a row it can't use. [onRows] receives each successfully read range.
     */
    fun <T : Any> readTable(
        table: String,
        columns: List<String>,
        read: (SqlCursor) -> T?,
        onRows: (List<T?>) -> Unit,
    ): TableResult {
        if (timedOut) return TableResult(0, true)
        val maxRowId =
            guarded(onCorruption = { return TableResult(0, false) }) { singleLong("SELECT max(rowid) FROM $table") }
                ?: return TableResult(0, false)
        val select = "SELECT ${columns.joinToString()} FROM $table WHERE rowid BETWEEN ? AND ? ORDER BY rowid"
        val pending = ArrayDeque<LongRange>()
        var start = 1L
        while (start <= maxRowId) {
            pending.addLast(start..minOf(start + chunkSize - 1, maxRowId))
            start += chunkSize
        }
        var unreadable = 0
        while (pending.isNotEmpty()) {
            if (clock.now() >= deadline) {
                timedOut = true
                return TableResult(unreadable, true)
            }
            val range = pending.removeFirst()
            val rows = guarded(onCorruption = { null }) { readRange(select, range, read) }
            when {
                rows != null -> onRows(rows)
                range.first == range.last -> unreadable++
                else -> {
                    val mid = range.first + (range.last - range.first) / 2
                    pending.addFirst(mid + 1..range.last)
                    pending.addFirst(range.first..mid)
                }
            }
        }
        return TableResult(unreadable, false)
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
     * Runs [block], turning SQLite corruption into [onCorruption] and a missing table into null.
     * Every other error is rethrown unchanged.
     */
    @Suppress("TooGenericExceptionCaught") // Rethrows everything except the two named SQLite conditions.
    private inline fun <R> guarded(
        onCorruption: () -> R?,
        block: () -> R?,
    ): R? =
        try {
            block()
        } catch (error: Exception) {
            when {
                isCorruption(error) -> onCorruption()
                error.isMissingTable() -> null
                else -> throw error
            }
        }

    private fun Throwable.isMissingTable(): Boolean =
        generateSequence(this) {
            it.cause
        }.take(MAX_CAUSES).any { it.message.orEmpty().contains("no such table") }

    companion object {
        const val DEFAULT_CHUNK = 500L
        private const val MAX_CAUSES = 10
    }
}
