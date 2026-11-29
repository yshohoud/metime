package app.metime.core.platform

import okio.FileSystem
import okio.Path
import kotlin.time.Instant

/**
 * Everything the shared core needs from the platform (Constitution VIII). Each app supplies the
 * real adapters; tests supply fakes (Constitution IX).
 */
class PlatformServices(
    val fileSystem: FileSystem,
    val locations: AppStorageLocations,
    val clock: Clock,
    val freeSpace: FreeSpace,
    val appInfo: AppInfo,
    val databaseDrivers: DatabaseDriverFactory,
    val imagePixels: ImagePixelSource,
    val diagnostics: DiagnosticsBridge,
    /** Marks a folder as left out of the platform's backups (iOS); Android uses backup rules instead. */
    val backupExclusion: BackupExclusion = BackupExclusion { },
)

/** Excludes a folder from device backup and phone transfer (invariant 19). */
fun interface BackupExclusion {
    fun exclude(directory: Path)
}

/** Current time. Tests replace it to move time forward (24-hour rule, recovery budget). */
fun interface Clock {
    fun now(): Instant
}

/** Free bytes on the volume that holds [path]. */
fun interface FreeSpace {
    fun freeBytes(path: Path): Long
}

enum class Platform(val wireName: String) { IOS("ios"), ANDROID("android") }

interface AppInfo {
    val version: String
    val build: String
    val platform: Platform
}

/** Decodes an image the UI hands over into a small ARGB pixel grid (used by the color engine, US2). */
fun interface ImagePixelSource {
    fun pixels(
        image: ByteArray,
        maxSize: Int,
    ): IntArray?
}

/**
 * Bridge to the diagnostics SDK (research.md R11). The core never initializes the SDK itself; it
 * asks the bridge to start or stop capture only after the user has opted in (US3).
 */
interface DiagnosticsBridge {
    fun startCrashReports()

    fun startUsageDiagnostics()

    fun stopAll()
}

/** A bridge that does nothing: used until the opt-in diagnostics feature (US3) lands. */
object NoDiagnostics : DiagnosticsBridge {
    override fun startCrashReports() = Unit

    override fun startUsageDiagnostics() = Unit

    override fun stopAll() = Unit
}

/** App-owned storage layout (data-model.md, Files outside the database). Erase only deletes under [root]. */
class AppStorageLocations(val root: Path) {
    val libraryDb: Path = root / "library.db"
    val backupsDir: Path = root / "backups"
    val quarantineDir: Path = root / "quarantine"
    val cacheDir: Path = root / "cache"
    val exportsTmpDir: Path = cacheDir / "exports"
    val workDir: Path = cacheDir / "work"
    val downloadsDir: Path = root / "downloads"
    val erasePendingMarker: Path = root / "erase-pending"
    val diagnosticsDir: Path = root / "diagnostics"
    val installIdFile: Path = diagnosticsDir / "install-id"

    /** The database file plus its SQLite side files. */
    fun databaseFiles(db: Path): List<Path> = listOf(db, sidecar(db, "-wal"), sidecar(db, "-shm"))

    private fun sidecar(
        db: Path,
        suffix: String,
    ): Path = db.parent!! / (db.name + suffix)
}
