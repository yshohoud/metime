package app.metime.core.library

import app.cash.sqldelight.db.SqlDriver
import app.metime.core.RecoveredKind
import app.metime.core.RecoveryReport
import app.metime.core.StartupProgress
import app.metime.core.TableCounts
import app.metime.core.logging.coreLog
import app.metime.core.platform.PlatformServices
import app.metime.core.platform.isStorageFailure
import okio.IOException
import okio.Path
import kotlin.time.Instant

/**
 * Opens the library: integrity check, automatic repair, then migration (research.md R4).
 *
 * A repair is resumable (T109, T131): before anything moves, a `repair-pending` marker in
 * `quarantine/` records where the damaged library goes. Side files move before the main file, so
 * "the quarantined file exists" means the move finished. The repair writes into a staging database
 * that only becomes the library once complete, and the marker is deleted last. If the app is
 * killed part-way, the next launch finishes the move and repairs again. A repair that keeps failing
 * falls back to a fresh library after [RepairMarker.MAX_ATTEMPTS] tries, keeping the damaged copy
 * (T132); running out of space is reported as [Result.RepairNeedsSpace] and retried later.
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

        data class RepairNeedsSpace(
            val neededBytes: Long,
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
                openChecked() ?: run {
                    // Damaged: until it's repaired, nothing else writes into it (CaptureCore checks).
                    try {
                        fs.createDirectories(locations.quarantineDir)
                        fs.write(locations.needsRepairMarker) { writeUtf8("1") }
                    } catch (e: IOException) {
                        // A completely full disk: still report "needs space", not "couldn't start".
                        coreLog.w { "The needs-repair marker couldn't be written (${e::class.simpleName})" }
                    }
                    return recover()
                }
            } else {
                quarantine.moveStraySidecars(db)
                platform.databaseDrivers.open(db)
            }
        return migrate(driver)
    }

    /** Brings the library up to date. The driver is always closed if anything here fails. */
    @Suppress("TooGenericExceptionCaught") // Closes the connection, then rethrows unchanged.
    private fun migrate(driver: SqlDriver): Result {
        val migrator = LibraryMigrator(platform, schema)
        val outcome =
            try {
                migrator.bringUpToDate(driver)
            } catch (error: Exception) {
                driver.close()
                throw error
            }
        return when (outcome) {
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
     * (FR-028, invariant 19). Only the library itself is backed up. A failed mark costs backup size,
     * not data, so it is logged and retried next launch instead of blocking startup (T138).
     */
    @Suppress("TooGenericExceptionCaught") // Non-essential: logged by type and retried next launch.
    private fun prepareFolders() {
        listOf(
            locations.cacheDir,
            locations.quarantineDir,
            locations.backupsDir,
            locations.downloadsDir,
            locations.diagnosticsDir,
        ).forEach { dir ->
            fs.createDirectories(dir)
            try {
                platform.backupExclusion.exclude(dir)
            } catch (error: Exception) {
                coreLog.w { "Couldn't exclude a folder from backup (${error::class.simpleName}); retrying next launch" }
            }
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
        // Room for a working copy and the repaired library; nothing moves if there isn't (T132).
        val needed = requiredSpace(db)
        if (platform.freeSpace.freeBytes(locations.root) < needed) {
            coreLog.w { "Not enough free space to repair the library" }
            return Result.RepairNeedsSpace(needed)
        }
        val repairer = LibraryRepairer(platform)
        // A damaged library from a newer app version is left untouched for that version to repair
        // (T112): repairing it down to this schema would drop the newer data.
        val version = storageSafe(needed) { repairer.peekSchemaVersion(db) }.orPostponed { return it }
        if (version != null && version > schema.version) {
            coreLog.w { "Damaged library is from a newer version ($version > ${schema.version}); leaving it untouched" }
            return Result.MigrationFailed(version, schema.version)
        }
        val target = quarantine.reserve()
        val pending = RepairMarker.Pending(target.path.name, target.at, attempts = 1)
        marker.write(pending)
        quarantine.moveInto(db, target.path)
        return repairOrPostpone(pending, needed)
    }

    /** Finishes a repair an earlier launch didn't complete; null when there is nothing to resume. */
    private fun resume(pending: RepairMarker.Pending): Result? {
        val quarantined = locations.quarantineDir / pending.fileName
        // Finish an interrupted quarantine first: idempotent, it moves only what is still in place.
        quarantine.moveInto(locations.libraryDb, quarantined)
        if (!fs.exists(quarantined)) {
            coreLog.w { "A pending repair's quarantined library is missing; starting normally" }
            marker.delete()
            return null
        }
        if (pending.attempts >= RepairMarker.MAX_ATTEMPTS) {
            coreLog.w {
                "Library repair failed ${pending.attempts} times; starting a fresh library, keeping the damaged copy"
            }
            return startFresh(pending.at)
        }
        coreLog.i { "Resuming an interrupted library repair (attempt ${pending.attempts + 1})" }
        val next = pending.copy(attempts = pending.attempts + 1)
        marker.write(next)
        return repairOrPostpone(next, requiredSpace(quarantined))
    }

    /** Repairs, or reports a postponement when storage runs out (not counted as a failed attempt). */
    private fun repairOrPostpone(
        pending: RepairMarker.Pending,
        needed: Long,
    ): Result {
        val source = locations.quarantineDir / pending.fileName
        return storageSafe(needed) { repair(source, pending.at) }.orPostponed { postponed ->
            marker.write(pending.copy(attempts = pending.attempts - 1))
            postponed
        }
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
        installStaging(staging)
        marker.delete()
        return Result.Recovered(LibraryConnection(platform.databaseDrivers.open(locations.libraryDb)), report)
    }

    /** After too many failed repairs: a fresh library, with every kind of content reported as lost. */
    private fun startFresh(quarantinedAt: Instant): Result {
        quarantine.moveStraySidecars(locations.libraryDb)
        val driver = platform.databaseDrivers.open(locations.libraryDb)
        LibraryMigrator(platform, schema).bringUpToDate(driver)
        marker.delete()
        val report =
            RecoveryReport(
                quarantinedAt,
                TableCounts(),
                TableCounts(),
                timedOut = false,
                incomplete = RecoveredKind.entries.toSet(),
            )
        return Result.Recovered(LibraryConnection(driver), report)
    }

    /**
     * Moves the completed staging database into place. Anything already at the library location
     * (from a crash during an earlier swap) is moved aside into quarantine, never deleted (T131).
     */
    private fun installStaging(staging: Path) {
        val live = locations.databaseFiles(locations.libraryDb)
        if (live.any { fs.exists(it) }) {
            val aside = quarantine.reserve().path
            live.zip(locations.databaseFiles(aside)).forEach { (from, to) ->
                if (fs.exists(from)) fs.atomicMove(from, to)
            }
        }
        // Side files first, the main file last, matching the quarantine order.
        locations.databaseFiles(staging).zip(live).reversed().forEach { (from, to) ->
            if (fs.exists(from)) fs.atomicMove(from, to)
        }
    }

    /** Space for a working copy and the repaired library, plus a margin. */
    private fun requiredSpace(db: Path): Long {
        val size = locations.databaseFiles(db).sumOf { fs.metadataOrNull(it)?.size ?: 0L }
        return size * 2 + SPACE_MARGIN_BYTES
    }

    /** Runs [block], turning a storage failure (disk full, I/O) into a postponement. */
    @Suppress("TooGenericExceptionCaught") // Only storage failures are handled; everything else is rethrown.
    private inline fun <T> storageSafe(
        needed: Long,
        block: () -> T,
    ): Outcome<T> =
        try {
            Outcome(block(), null)
        } catch (error: Exception) {
            if (!error.isStorageFailure() || platform.databaseDrivers.isCorruption(error)) throw error
            coreLog.w { "Library repair ran out of storage (${error::class.simpleName}); postponed" }
            clearWorkDir()
            Outcome(null, Result.RepairNeedsSpace(needed))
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

    private companion object {
        const val SPACE_MARGIN_BYTES = 5L * 1024 * 1024
    }
}

/** A step that either produced [value] or was postponed because storage ran out. */
private class Outcome<T>(
    val value: T?,
    val postponed: LibraryOpener.Result.RepairNeedsSpace?,
)

private inline fun <T> Outcome<T>.orPostponed(onPostponed: (LibraryOpener.Result.RepairNeedsSpace) -> T): T =
    if (postponed != null) {
        onPostponed(postponed)
    } else {
        @Suppress("UNCHECKED_CAST")
        (value as T)
    }

/**
 * The `repair-pending` marker: which quarantined file a repair is copying from, when it was
 * quarantined, and how many attempts have been made. It lives in `quarantine/`, which is excluded
 * from backups (T138), so a restore can never bring back a marker without its damaged library.
 */
internal class RepairMarker(
    private val platform: PlatformServices,
) {
    data class Pending(
        val fileName: String,
        val at: Instant,
        val attempts: Int,
    )

    private val path: Path get() = platform.locations.repairPendingMarker

    fun read(): Pending? {
        val fs = platform.fileSystem
        if (!fs.exists(path)) return null
        val lines = fs.read(path) { readUtf8() }.lines()
        val millis = lines.getOrNull(1)?.toLongOrNull()
        val name = lines.firstOrNull()?.takeIf { it.endsWith(".db") && '/' !in it }
        val attempts = lines.getOrNull(2)?.toIntOrNull() ?: 1
        if (name == null || millis == null) {
            coreLog.w { "A repair marker couldn't be read; ignoring it" }
            return null
        }
        return Pending(name, Instant.fromEpochMilliseconds(millis), attempts)
    }

    /** Written to a temporary file and moved into place, so a crash never leaves half a marker. */
    fun write(pending: Pending) {
        val fs = platform.fileSystem
        fs.createDirectories(platform.locations.quarantineDir)
        val temp = path.parent!! / "repair-pending.tmp"
        fs.write(temp) { writeUtf8("${pending.fileName}\n${pending.at.toEpochMilliseconds()}\n${pending.attempts}\n") }
        fs.atomicMove(temp, path)
    }

    fun delete() = platform.fileSystem.delete(path, mustExist = false)

    companion object {
        /** Repair attempts before falling back to a fresh library (T132). */
        const val MAX_ATTEMPTS = 3
    }
}
