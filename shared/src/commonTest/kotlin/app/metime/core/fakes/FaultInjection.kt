package app.metime.core.fakes

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import app.metime.core.platform.DatabaseDriverFactory
import okio.FileSystem
import okio.ForwardingFileSystem
import okio.IOException
import okio.Path
import okio.Sink

/** The message SQLite gives for a damaged page, recognised by `isSqliteCorruption()`. */
const val CORRUPT_MESSAGE = "[SQLITE_CORRUPT] database disk image is malformed"

/** Captures the values a query binds, so a fake can decide what to do with them. */
class RecordingStatement : SqlPreparedStatement {
    val longs = mutableMapOf<Int, Long?>()

    override fun bindBytes(
        index: Int,
        bytes: ByteArray?,
    ) = Unit

    override fun bindLong(
        index: Int,
        long: Long?,
    ) {
        longs[index] = long
    }

    override fun bindDouble(
        index: Int,
        double: Double?,
    ) = Unit

    override fun bindString(
        index: Int,
        string: String?,
    ) = Unit

    override fun bindBoolean(
        index: Int,
        boolean: Boolean?,
    ) = Unit
}

/**
 * Opens real databases, but for files whose path contains [pathMarker] it can report corruption on
 * chosen queries (simulating damaged pages) or fail chosen writes with a non-corruption error.
 */
class FaultyDriverFactory(
    private val real: DatabaseDriverFactory,
    private val pathMarker: String,
    /** Return true to report corruption for this query and its bound longs. */
    private val corruptQuery: (sql: String, longs: Map<Int, Long?>) -> Boolean = { _, _ -> false },
    /** Return true to fail this write with an IllegalStateException. */
    private val failWrite: (sql: String, count: Int) -> Boolean = { _, _ -> false },
) : DatabaseDriverFactory {
    override fun open(
        db: Path,
        foreignKeys: Boolean,
    ): SqlDriver {
        val delegate = real.open(db, foreignKeys)
        if (!db.toString().contains(pathMarker)) return delegate
        var writes = 0
        return object : SqlDriver by delegate {
            override fun <R> executeQuery(
                identifier: Int?,
                sql: String,
                mapper: (SqlCursor) -> QueryResult<R>,
                parameters: Int,
                binders: (SqlPreparedStatement.() -> Unit)?,
            ): QueryResult<R> {
                val recorded = RecordingStatement().also { binders?.invoke(it) }
                if (corruptQuery(sql, recorded.longs)) throw IllegalStateException(CORRUPT_MESSAGE)
                return delegate.executeQuery(identifier, sql, mapper, parameters, binders)
            }

            override fun execute(
                identifier: Int?,
                sql: String,
                parameters: Int,
                binders: (SqlPreparedStatement.() -> Unit)?,
            ): QueryResult<Long> {
                if (sql.trimStart().startsWith("INSERT", ignoreCase = true)) {
                    writes++
                    if (failWrite(sql, writes)) error("simulated write failure (not corruption)")
                }
                return delegate.execute(identifier, sql, parameters, binders)
            }
        }
    }
}

/** A file system whose copies and writes into paths containing [failInside] fail like a full disk. */
class FullDiskFileSystem(
    delegate: FileSystem,
    private val failInside: String,
) : ForwardingFileSystem(delegate) {
    override fun sink(
        file: Path,
        mustCreate: Boolean,
    ): Sink {
        if (file.toString().contains(failInside)) throw IOException("No space left on device")
        return super.sink(file, mustCreate)
    }
}
