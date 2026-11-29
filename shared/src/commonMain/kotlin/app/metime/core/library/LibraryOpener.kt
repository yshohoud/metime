package app.metime.core.library

import app.cash.sqldelight.db.SqlDriver
import app.metime.core.RecoveryReport
import app.metime.core.StartupProgress
import app.metime.core.logging.coreLog
import app.metime.core.platform.PlatformServices
import okio.Path
import kotlin.time.Instant

/**
 * Opens the library: integrity check, automatic repair, then migration (research.md R4).
 *
 * A repair is resumable (T109): before anything moves, a `repair-pending` marker records where the
 * damaged library is quarantined. The repair writes into a staging database that only becomes the
 * library once complete, and the marker is deleted last. If the app is killed or the repair fails
 * part-way, the next launch starts the repair again from the quarantined copy, so a half-copied
 * library is never opened as if it were complete.
 */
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

    private val fs get() = platform.fileSystem
    private val locations get() = platform.locations
    private val quarantine = QuarantineManager(platform)
    private val marker = RepairMarker(platform)

    fun open(): Result {
        fs.createDirectories(locations.root)
        prepareFolders()
        clearWorkDir()
        marker.read()?.let { pending -> resume(pending)?.let { return it } }
        val db = locations.libraryDb
        val driver =
            if (fs.exists(db)) {
                openChecked() ?: return recover()
            } else {
                quarantine.moveStraySidecars(db)
                platform.databaseDrivers.open(db)
            }
        return migrate(driver)
    }

    private fun migrate(driver: SqlDriver): Result {
        val migrator = LibraryMigrator(platform, schema)
        return when (val outcome = migrator.bringUpToDate(driver)) {
            is LibraryMigrator.Outcome.Failed -> {
                driver.close()
                Result.MigrationFailed(outcome.fromVersion, outcome.toVersion)
            }
            is LibraryMigrator.Outcome.NeedsMigration -> {
                driver.close()
                val db = locations.libraryDb
                val migrating = platform.databaseDrivers.open(db, foreignKeys = false)
                val result =
                    try {
                        migrator.migrate(migrating, outcome.fromVersion, outcome.toVersion)
                    } finally {
                        migrating.close()
                    }
                if (result is LibraryMigrator.Outcome.Failed) {
                    Result.MigrationFailed(result.fromVersion, result.toVersion)
                } else {
                    Result.Opened(LibraryConnection(platform.databaseDrivers.open(db)))
                }
            }
            else -> Result.Opened(LibraryConnection(driver))
        }
    }

    /**
     * Creates the folders that must never move to a new phone and marks them excluded from backup
     * (FR-028, invariant 19). Only the library itself is backed up.
     */
    private fun prepareFolders() {
        listOf(
            locations.cacheDir,
            locations.quarantineDir,
            locations.backupsDir,
            locations.downloadsDir,
            locations.diagnosticsDir,
        ).forEach { dir ->
            fs.createDirectories(dir)
            platform.backupExclusion.exclude(dir)
        }
    }

    /** Working copies and staging files from an earlier run are never needed again. */
    private fun clearWorkDir() {
        if (fs.exists(locations.workDir)) fs.deleteRecursively(locations.workDir)
    }

    /**
     * Opens and checks the existing library; null means it is damaged. A library whose schema record
     * is missing while its tables exist can't be trusted either.
     */
    @Suppress("TooGenericExceptionCaught") // Only SQLite corruption is handled; everything else is rethrown.
    private fun openChecked(): SqlDriver? {
        var driver: SqlDriver? = null
        try {
            driver = platform.databaseDrivers.open(locations.libraryDb)
            val intact = LibraryConnection.quickCheck(driver)
            val recordMissing =
                intact &&
                    LibraryConnection.schemaVersion(driver) == 0L &&
                    LibraryConnection.hasTable(driver, "content_item")
            if (intact && !recordMissing) return driver
            coreLog.w {
                if (intact) "Library has tables but no schema record" else "Library failed its integrity check"
            }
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
        val db = locations.libraryDb
        // A damaged library from a newer app version is left untouched for that version to repair
        // (T112): repairing it down to this schema would drop the newer data.
        val repairer = LibraryRepairer(platform)
        val version = repairer.peekSchemaVersion(db)
        if (version != null && version > schema.version) {
            coreLog.w { "Damaged library is from a newer version ($version > ${schema.version}); leaving it untouched" }
            return Result.MigrationFailed(version, schema.version)
        }
        val target = quarantine.reserve()
        marker.write(RepairMarker.Pending(target.path.name, target.at))
        quarantine.moveInto(db, target.path)
        return repair(target.path, target.at)
    }

    /** Finishes a repair an earlier launch didn't complete; null when there is nothing to resume. */
    private fun resume(pending: RepairMarker.Pending): Result? {
        val quarantined = locations.quarantineDir / pending.fileName
        if (!fs.exists(quarantined) &&
            fs.exists(locations.libraryDb)
        ) {
            quarantine.moveInto(locations.libraryDb, quarantined)
        }
        if (!fs.exists(quarantined)) {
            coreLog.w { "A pending repair's quarantined library is missing; starting normally" }
            marker.delete()
            return null
        }
        coreLog.i { "Resuming an interrupted library repair" }
        return repair(quarantined, pending.at)
    }

    private fun repair(
        source: Path,
        quarantinedAt: Instant,
    ): Result {
        val staging = locations.workDir / "staging.db"
        fs.createDirectories(locations.workDir)
        locations.databaseFiles(staging).forEach { fs.delete(it, mustExist = false) }
        val report: RecoveryReport
        val driver = platform.databaseDrivers.open(staging)
        try {
            LibraryMigrator(platform, schema).bringUpToDate(driver)
            report =
                LibraryRepairer(platform)
                    .repair(source, LibraryConnection(driver)) { onProgress(it) }
                    .copy(quarantinedAt = quarantinedAt)
        } finally {
            driver.close()
            onProgress(null)
        }
        // Only a complete repair becomes the library; the marker goes last.
        locations.databaseFiles(staging).zip(locations.databaseFiles(locations.libraryDb)).forEach { (from, to) ->
            fs.delete(to, mustExist = false)
            if (fs.exists(from)) fs.atomicMove(from, to)
        }
        marker.delete()
        return Result.Recovered(LibraryConnection(platform.databaseDrivers.open(locations.libraryDb)), report)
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

/** The `repair-pending` marker: which quarantined file a repair is copying from, and when it was quarantined. */
internal class RepairMarker(
    private val platform: PlatformServices,
) {
    data class Pending(
        val fileName: String,
        val at: Instant,
    )

    private val path: Path get() = platform.locations.root / "repair-pending"

    fun read(): Pending? {
        val fs = platform.fileSystem
        if (!fs.exists(path)) return null
        val lines = fs.read(path) { readUtf8() }.lines()
        val millis = lines.getOrNull(1)?.toLongOrNull()
        val name = lines.firstOrNull()?.takeIf { it.endsWith(".db") && '/' !in it }
        return if (name != null && millis != null) Pending(name, Instant.fromEpochMilliseconds(millis)) else null
    }

    /** Written to a temporary file and moved into place, so a crash never leaves half a marker. */
    fun write(pending: Pending) {
        val fs = platform.fileSystem
        val temp = path.parent!! / "repair-pending.tmp"
        fs.write(temp) { writeUtf8("${pending.fileName}\n${pending.at.toEpochMilliseconds()}\n") }
        fs.atomicMove(temp, path)
    }

    fun delete() = platform.fileSystem.delete(path, mustExist = false)
}
