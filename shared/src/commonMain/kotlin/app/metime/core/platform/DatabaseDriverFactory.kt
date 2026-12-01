package app.metime.core.platform

import app.cash.sqldelight.db.SqlDriver
import okio.Path

/**
 * Opens SQLite connections. Drivers MUST NOT create or migrate the schema themselves (the core's
 * migrator does that, with a backup first) and MUST NOT delete a database they find corrupted.
 */
interface DatabaseDriverFactory {
    /**
     * Opens [db]. Migrations open it with [foreignKeys] off for the whole connection: SQLite only
     * honours that setting outside a transaction, and table rebuilds would otherwise cascade deletes.
     */
    fun open(
        db: Path,
        foreignKeys: Boolean = true,
    ): SqlDriver

    /** True when [error] is SQLite reporting a damaged or non-database file. */
    fun isCorruption(error: Throwable): Boolean = error.isSqliteCorruption()

    /** True when [error] is SQLite rejecting a row for a constraint (CHECK, UNIQUE, NOT NULL, foreign key). */
    fun isConstraintViolation(error: Throwable): Boolean =
        generateSequence(error) { it.cause }.take(MAX_CAUSE_DEPTH).any {
            it.message.orEmpty().contains("SQLITE_CONSTRAINT", ignoreCase = true) ||
                it.message.orEmpty().contains("constraint failed", ignoreCase = true) ||
                it::class.simpleName == "SQLiteConstraintException"
        }
}

private val corruptionMarkers =
    listOf(
        "SQLITE_CORRUPT",
        "SQLITE_NOTADB",
        "database disk image is malformed",
        "file is not a database",
        "file is encrypted or is not a database",
    )

/** True when [this] is the disk running out of space (SQLITE_FULL, ENOSPC) or another I/O failure. */
fun Throwable.isStorageFailure(): Boolean =
    generateSequence(this) { it.cause }.take(MAX_CAUSE_DEPTH).any { error ->
        val message = error.message.orEmpty()
        error is okio.IOException ||
            listOf("SQLITE_FULL", "disk is full", "No space left", "SQLITE_IOERR", "disk I/O error")
                .any { message.contains(it, ignoreCase = true) } ||
            error::class.simpleName == "SQLiteFullException"
    }

/** Walks the cause chain looking for SQLite's corruption errors (SQLITE_CORRUPT = 11, SQLITE_NOTADB = 26). */
fun Throwable.isSqliteCorruption(): Boolean =
    generateSequence(this) { it.cause }.take(MAX_CAUSE_DEPTH).any { error ->
        val message = error.message.orEmpty()
        corruptionMarkers.any { message.contains(it, ignoreCase = true) } ||
            error::class.simpleName == "SQLiteDatabaseCorruptException"
    }

private const val MAX_CAUSE_DEPTH = 10

/**
 * How long a write waits for another connection's write to finish before failing. The iOS app and
 * its Share Extension write the same library from two processes (feature 003, research.md R11).
 */
const val BUSY_TIMEOUT_MILLIS = 2_000

/**
 * True when [this] is another connection holding the library (SQLITE_BUSY, SQLITE_LOCKED or a stale
 * snapshot): the work can simply be tried again (feature 003 review H1).
 */
fun Throwable.isSqliteBusy(): Boolean =
    generateSequence(this) { it.cause }.take(MAX_CAUSE_DEPTH).any { error ->
        val message = error.message.orEmpty()
        listOf("SQLITE_BUSY", "SQLITE_LOCKED", "database is locked", "database table is locked")
            .any { message.contains(it, ignoreCase = true) } ||
            error::class.simpleName in setOf("SQLiteDatabaseLockedException", "SQLiteTableLockedException")
    }
