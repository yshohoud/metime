package app.metime.core.platform

import app.cash.sqldelight.db.SqlDriver
import okio.Path

/**
 * Opens SQLite connections. Drivers MUST NOT create or migrate the schema themselves (the core's
 * migrator does that, with a backup first) and MUST NOT delete a database they find corrupted.
 */
interface DatabaseDriverFactory {
    fun open(db: Path): SqlDriver

    /** True when [error] is SQLite reporting a damaged or non-database file. */
    fun isCorruption(error: Throwable): Boolean = error.isSqliteCorruption()
}

private val corruptionMarkers =
    listOf(
        "SQLITE_CORRUPT",
        "SQLITE_NOTADB",
        "database disk image is malformed",
        "file is not a database",
        "file is encrypted or is not a database",
    )

/** Walks the cause chain looking for SQLite's corruption errors (SQLITE_CORRUPT = 11, SQLITE_NOTADB = 26). */
fun Throwable.isSqliteCorruption(): Boolean =
    generateSequence(this) { it.cause }.take(MAX_CAUSE_DEPTH).any { error ->
        val message = error.message.orEmpty()
        corruptionMarkers.any { message.contains(it, ignoreCase = true) } ||
            error::class.simpleName == "SQLiteDatabaseCorruptException"
    }

private const val MAX_CAUSE_DEPTH = 10
