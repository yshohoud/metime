package app.metime.core.platform

import okio.FileSystem
import okio.Path
import kotlin.time.Instant

/**
 * Everything the shared core needs from the platform (Constitution VIII). Each app supplies the
 * real adapters; tests supply fakes (Constitution IX).
 */
@Suppress("LongParameterList") // One adapter per platform service; most have defaults.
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
    /** What the details lookup needs from the platform (feature 003). */
    val lookup: LookupPlatform = LookupPlatform(),
    /** Keeps another process (the iOS Share Extension) out while the app opens or erases the library. */
    val libraryLock: LibraryLock = NoLibraryLock,
    /** Shows' usernames and passwords (feature 005, research R5). */
    val credentials: CredentialStore = UnavailableCredentialStore,
    /**
     * Whether this platform's app offers podcasts and blogs yet (feature 005, research R15). While
     * false, shared feed addresses are saved as links and no show UI is shown.
     */
    val supportsShows: Boolean = false,
    /**
     * Whether this platform's app offers playlists yet (feature 006, plan Complexity Tracking): Android
     * turns it on at its merge point (T065), iOS once its phase is done (T079).
     */
    val supportsPlaylists: Boolean = false,
    /**
     * Whether this platform's app offers music albums from local folders yet (feature 007): on in
     * debug builds only until both apps are done (tasks.md T078).
     */
    val supportsMusicFolders: Boolean = false,
)

/**
 * A lock on the library shared between processes (feature 003 review M6). The app holds it
 * exclusively while it opens, checks, repairs, migrates or erases the library; the Share Extension
 * holds it shared while it saves, and leaves the share queued when it can't have it.
 */
interface LibraryLock {
    /** Runs [block] holding the lock exclusively, waiting for shared holders to finish. */
    fun <T> exclusive(block: () -> T): T

    /** The lock held shared, or null at once if it's held exclusively. Close to release it. */
    fun tryShared(): AutoCloseable?
}

/** No other process shares the library (Android, where the share target runs in the app's process). */
object NoLibraryLock : LibraryLock {
    override fun <T> exclusive(block: () -> T): T = block()

    override fun tryShared(): AutoCloseable = AutoCloseable { }
}

/** The platform's part in the details lookup (feature 003, research.md R6). */
class LookupPlatform(
    /** Turns a picture into a card-sized JPEG to keep with its item (FR-015b). */
    val pictures: PictureProcessor = PictureProcessor { _, _ -> null },
    /** True where the operating system has a link-preview service the app can ask (iOS, research.md R6b). */
    val hasSystemLinkPreview: Boolean = false,
)

/**
 * Decodes a picture (with a pixel limit), scales it to at most [maxSide] pixels on its long side and
 * encodes it as JPEG, with the platform's own image code. Null when it can't be decoded.
 */
fun interface PictureProcessor {
    fun cardJpeg(
        encoded: ByteArray,
        maxSide: Int,
    ): ByteArray?
}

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

    /**
     * The app's own ID (Android application ID, iOS bundle ID). Embedded players whose terms require
     * the app to identify itself are given `https://<appId>` (feature 004, research R4, R11).
     */
    val appId: String
}

/** Decodes an image the UI hands over into a small ARGB pixel grid (used by the color engine, US2). */
fun interface ImagePixelSource {
    fun pixels(
        image: ByteArray,
        maxSize: Int,
    ): IntArray?
}

/** What the user has opted in to (FR-016), and the random per-install ID sent with events. */
data class DiagnosticsConfig(
    /** Crashes and unhandled errors. */
    val crashReports: Boolean,
    /** Handled errors and performance timings (launch, screen load). */
    val usageDiagnostics: Boolean,
    val installId: String,
)

/**
 * Bridge to the diagnostics SDK (research.md R11). The core calls it only after the user opts in:
 * with both settings off the SDK is never initialized, so nothing can reach the network (SC-008).
 * Every event the SDK would send goes through [app.metime.core.diagnostics.DiagnosticsScrubber]
 * first (FR-025).
 */
interface DiagnosticsBridge {
    /** Initializes the SDK, or changes what it captures if it's already running. */
    fun start(config: DiagnosticsConfig)

    /** Stops all capture, closes the SDK and deletes any queued, unsent events. */
    fun stop()
}

/** A bridge with no SDK behind it (tests, and builds without a DSN). */
object NoDiagnostics : DiagnosticsBridge {
    override fun start(config: DiagnosticsConfig) = Unit

    override fun stop() = Unit
}

/** App-owned storage layout (data-model.md, Files outside the database). Erase only deletes under [root]. */
class AppStorageLocations(val root: Path) {
    val libraryDb: Path = root / "library.db"
    val backupsDir: Path = root / "backups"
    val quarantineDir: Path = root / "quarantine"
    val cacheDir: Path = root / "cache"
    val exportsTmpDir: Path = cacheDir / "exports"
    val workDir: Path = cacheDir / "work"

    /** Library pictures (feature 002, FR-009a): the apps' image loaders keep at most 100 MB here. */
    val imageCacheDir: Path = cacheDir / "images"

    /** Card colours worked out from pictures, one small file each (research.md R6). */
    val paletteCacheDir: Path = cacheDir / "palettes"
    val downloadsDir: Path = root / "downloads"

    /** Shares waiting to be applied to the library (feature 003, research.md R1). Backed up. */
    val inboxDir: Path = root / "inbox"

    /** Pictures kept as item data, one per item (feature 003, FR-015b). Backed up. */
    val picturesDir: Path = root / "pictures"
    val erasePendingMarker: Path = root / "erase-pending"

    /**
     * Written when the library was found damaged and is waiting for repair (feature 003, T108
     * review): the iOS Share Extension leaves shares in the inbox rather than write into it.
     * Removed once the library opens again.
     */
    val needsRepairMarker: Path = quarantineDir / "needs-repair"

    /** The resumable repair's marker (LibraryOpener). */
    val repairPendingMarker: Path = quarantineDir / "repair-pending"
    val diagnosticsDir: Path = root / "diagnostics"
    val installIdFile: Path = diagnosticsDir / "install-id"

    /** The database file plus its SQLite side files. */
    fun databaseFiles(db: Path): List<Path> = listOf(db, sidecar(db, "-wal"), sidecar(db, "-shm"))

    private fun sidecar(
        db: Path,
        suffix: String,
    ): Path = db.parent!! / (db.name + suffix)
}
