package app.metime.core.library

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.metime.core.logging.coreLog
import app.metime.core.platform.PlatformServices
import app.metime.db.LibraryDatabase
import okio.IOException

/**
 * Brings a library to the current schema (T027, research.md R4): takes a backup before migrating,
 * runs every pending migration in one transaction on a connection with foreign keys off (so table
 * rebuilds don't cascade), checks foreign keys before committing, rolls back on failure, and
 * deletes backups after the next successful launch.
 */
internal class LibraryMigrator(
    private val platform: PlatformServices,
    private val schema: LibrarySchema,
) {
    sealed interface Outcome {
        data object UpToDate : Outcome

        data object Created : Outcome

        data object Migrated : Outcome

        /** The library needs migrating; call [migrate] on a connection opened with foreign keys off. */
        data class NeedsMigration(
            val fromVersion: Long,
            val toVersion: Long,
        ) : Outcome

        data class Failed(
            val fromVersion: Long,
            val toVersion: Long,
        ) : Outcome
    }

    fun bringUpToDate(driver: SqlDriver): Outcome {
        val current = LibraryConnection.schemaVersion(driver)
        val target = schema.version
        return when {
            current == 0L -> {
                LibraryDatabase(driver).transaction {
                    schema.create(driver)
                    LibraryConnection.setSchemaVersion(driver, target)
                }
                Outcome.Created
            }
            current == target -> {
                deleteBackups()
                Outcome.UpToDate
            }
            current > target -> {
                coreLog.w { "Library schema $current is newer than this app ($target); leaving it untouched" }
                Outcome.Failed(current, target)
            }
            else -> Outcome.NeedsMigration(current, target)
        }
    }

    /**
     * Any failure inside a migration means the same thing: roll back, keep the backup and report
     * it. That is a handled outcome, not a swallowed error (Constitution XI).
     */
    @Suppress("TooGenericExceptionCaught")
    fun migrate(
        driver: SqlDriver,
        from: Long,
        to: Long,
    ): Outcome {
        if (!backup(driver, from)) return Outcome.Failed(from, to)
        return try {
            LibraryDatabase(driver).transaction {
                schema.migrate(driver, from, to)
                check(!hasForeignKeyViolations(driver)) { "Migration left rows that break foreign keys" }
                LibraryConnection.setSchemaVersion(driver, to)
            }
            coreLog.i { "Library migrated from schema $from to $to" }
            Outcome.Migrated
        } catch (error: Exception) {
            // Type only: exception messages can carry values or paths (Constitution X).
            coreLog.e {
                "Library migration from $from to $to failed (${error::class.simpleName}); rolled back, backup kept"
            }
            Outcome.Failed(from, to)
        }
    }

    private fun hasForeignKeyViolations(driver: SqlDriver): Boolean =
        driver
            .executeQuery(
                null,
                "PRAGMA foreign_key_check",
                { cursor -> QueryResult.Value(cursor.next().value) },
                0,
            ).value

    /**
     * Copies the library and its side files to `backups/` before migrating. Returns false, leaving
     * no partial backup, when there isn't room for it (spec edge case: low storage after an upgrade).
     */
    private fun backup(
        driver: SqlDriver,
        version: Long,
    ): Boolean {
        val fs = platform.fileSystem
        val locations = platform.locations
        LibraryConnection.checkpoint(driver)
        val sources = locations.databaseFiles(locations.libraryDb)
        val needed = sources.sumOf { fs.metadataOrNull(it)?.size ?: 0L } + BACKUP_MARGIN_BYTES
        if (platform.freeSpace.freeBytes(locations.root) < needed) {
            coreLog.w { "Not enough free space to back up the library before migrating" }
            return false
        }
        fs.createDirectories(locations.backupsDir)
        val targets = locations.databaseFiles(locations.backupsDir / "library-backup-v$version.db")
        targets.forEach { fs.delete(it, mustExist = false) }
        return try {
            // The side files are copied too, in case the checkpoint couldn't empty the log.
            sources.zip(targets).forEach { (from, to) -> if (fs.exists(from)) fs.copy(from, to) }
            true
        } catch (error: IOException) {
            coreLog.w { "Library backup failed (${error::class.simpleName}); migration not attempted" }
            targets.forEach { fs.delete(it, mustExist = false) }
            false
        }
    }

    /** Empties the backups folder (kept, so its backup exclusion stays in place). */
    private fun deleteBackups() {
        val fs = platform.fileSystem
        val dir = platform.locations.backupsDir
        if (fs.exists(dir)) fs.list(dir).forEach { fs.deleteRecursively(it) }
    }

    private companion object {
        const val BACKUP_MARGIN_BYTES = 5L * 1024 * 1024
    }
}
