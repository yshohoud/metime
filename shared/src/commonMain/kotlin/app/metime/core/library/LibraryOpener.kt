package app.metime.core.library

import app.cash.sqldelight.db.SqlDriver
import app.metime.core.RecoveryReport
import app.metime.core.StartupProgress
import app.metime.core.logging.coreLog
import app.metime.core.platform.PlatformServices

/** Opens the library: integrity check, automatic repair, then migration (research.md R4). */
internal class LibraryOpener(
    private val platform: PlatformServices,
    private val schema: LibrarySchema,
    private val onProgress: (StartupProgress?) -> Unit,
) {
    sealed interface Result {
        data class Opened(
            val connection: LibraryConnection,
        ) : Result

        data class Recovered(
            val connection: LibraryConnection,
            val report: RecoveryReport,
        ) : Result

        data class MigrationFailed(
            val fromVersion: Long,
            val toVersion: Long,
        ) : Result
    }

    fun open(): Result {
        val fs = platform.fileSystem
        val db = platform.locations.libraryDb
        fs.createDirectories(platform.locations.root)
        val driver =
            if (fs.exists(db)) {
                openChecked() ?: return recover()
            } else {
                platform.databaseDrivers.open(db)
            }
        return when (val outcome = LibraryMigrator(platform, schema).bringUpToDate(driver)) {
            is LibraryMigrator.Outcome.Failed -> {
                driver.close()
                Result.MigrationFailed(outcome.fromVersion, outcome.toVersion)
            }
            else -> Result.Opened(LibraryConnection(driver))
        }
    }

    /** Opens and checks the existing library; null means it is damaged. */
    @Suppress("TooGenericExceptionCaught") // Only SQLite corruption is handled; everything else is rethrown.
    private fun openChecked(): SqlDriver? {
        var driver: SqlDriver? = null
        try {
            driver = platform.databaseDrivers.open(platform.locations.libraryDb)
            if (LibraryConnection.quickCheck(driver)) return driver
            coreLog.w { "Library failed its integrity check" }
        } catch (error: Exception) {
            if (!platform.databaseDrivers.isCorruption(error)) {
                driver?.close()
                throw error
            }
            coreLog.w { "Library could not be read: ${error::class.simpleName}" }
        }
        closeQuietly(driver)
        return null
    }

    private fun recover(): Result {
        val quarantined = QuarantineManager(platform).quarantine(platform.locations.libraryDb)
        val driver = platform.databaseDrivers.open(platform.locations.libraryDb)
        LibraryMigrator(platform, schema).bringUpToDate(driver)
        val connection = LibraryConnection(driver)
        val report =
            try {
                LibraryRepairer(platform)
                    .repair(quarantined.path, connection) { onProgress(it) }
                    .copy(quarantinedAt = quarantined.at)
            } finally {
                onProgress(null)
            }
        return Result.Recovered(connection, report)
    }

    /** Closing a connection to a damaged file can itself fail with a corruption error. */
    @Suppress("TooGenericExceptionCaught")
    private fun closeQuietly(driver: SqlDriver?) {
        try {
            driver?.close()
        } catch (error: Exception) {
            if (!platform.databaseDrivers.isCorruption(error)) throw error
            coreLog.w { "Closing a damaged library reported corruption" }
        }
    }
}
