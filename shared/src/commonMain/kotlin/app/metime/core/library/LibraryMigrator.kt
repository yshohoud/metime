package app.metime.core.library

import app.cash.sqldelight.db.SqlDriver
import app.metime.core.logging.coreLog
import app.metime.core.platform.PlatformServices
import app.metime.db.LibraryDatabase

/**
 * Brings a library to the current schema (T027, research.md R4): takes a backup before migrating,
 * runs every pending migration in one transaction, rolls back on failure, and deletes backups
 * after the next successful launch.
 */
internal class LibraryMigrator(
    private val platform: PlatformServices,
    private val schema: LibrarySchema,
) {
    sealed interface Outcome {
        data object UpToDate : Outcome

        data object Created : Outcome

        data object Migrated : Outcome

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
            else -> migrate(driver, current, target)
        }
    }

    /**
     * Any failure inside a migration means the same thing: roll back, keep the backup and report
     * it. That is a handled outcome, not a swallowed error (Constitution XI).
     */
    @Suppress("TooGenericExceptionCaught")
    private fun migrate(
        driver: SqlDriver,
        from: Long,
        to: Long,
    ): Outcome {
        backup(driver, from)
        return try {
            LibraryDatabase(driver).transaction {
                schema.migrate(driver, from, to)
                LibraryConnection.setSchemaVersion(driver, to)
            }
            coreLog.i { "Library migrated from schema $from to $to" }
            Outcome.Migrated
        } catch (error: Exception) {
            coreLog.e(error) { "Library migration from $from to $to failed; rolled back, backup kept" }
            Outcome.Failed(from, to)
        }
    }

    private fun backup(
        driver: SqlDriver,
        version: Long,
    ) {
        val fs = platform.fileSystem
        val locations = platform.locations
        LibraryConnection.checkpoint(driver)
        fs.createDirectories(locations.backupsDir)
        val target = locations.backupsDir / "library-backup-v$version.db"
        fs.delete(target, mustExist = false)
        fs.copy(locations.libraryDb, target)
    }

    private fun deleteBackups() {
        val fs = platform.fileSystem
        val dir = platform.locations.backupsDir
        if (fs.exists(dir)) fs.deleteRecursively(dir)
    }
}
