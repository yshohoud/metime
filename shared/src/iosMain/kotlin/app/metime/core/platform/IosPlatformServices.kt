package app.metime.core.platform

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.native.NativeSqliteDriver
import co.touchlab.sqliter.DatabaseConfiguration
import co.touchlab.sqliter.JournalMode
import kotlinx.cinterop.ExperimentalForeignApi
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import platform.Foundation.NSBundle
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSystemFreeSize
import platform.Foundation.NSNumber
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import kotlin.experimental.ExperimentalNativeApi
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Clock as KotlinClock

/**
 * Where MeTime keeps its data on iOS (T032): the App Group container, shared with the Share
 * Extension (feature 003). Null when the container isn't available (a signing or entitlement
 * problem): the app then reports that it couldn't start instead of quietly keeping the library
 * somewhere the extension can't see (CLEANUP.md, feature 003 T018).
 */
@OptIn(ExperimentalForeignApi::class)
fun iosStorageRoot(appGroupId: String): String? {
    val container =
        NSFileManager.defaultManager.containerURLForSecurityApplicationGroupIdentifier(appGroupId)?.path
            ?: return null
    return (container.toPath() / "metime").toString()
}

/** Drivers used when the App Group container is missing: opening the library always fails (see [iosStorageRoot]). */
class MissingAppGroupDriverFactory : DatabaseDriverFactory {
    override fun open(
        db: Path,
        foreignKeys: Boolean,
    ): SqlDriver = error("The App Group container isn't available")
}

/** The system clock shifted by [offsetMillis] (0 in release builds; the debug menu can move it). */
fun offsetSystemClock(offsetMillis: Long): Clock = Clock { KotlinClock.System.now() + offsetMillis.milliseconds }

/** iOS adapters for the shared core, rooted at [root] (see [iosStorageRoot]). */
@Suppress("LongParameterList") // One parameter per platform adapter, given by the app or the Share Extension.
fun iosPlatformServices(
    root: String,
    version: String,
    build: String,
    clock: Clock,
    diagnostics: DiagnosticsBridge,
    databaseDrivers: DatabaseDriverFactory,
    lookup: LookupPlatform,
    keychain: KeychainAccess? = null,
): PlatformServices =
    iosPlatformServicesAt(
        root.toPath(),
        version,
        build,
        diagnostics,
        clock,
        databaseDrivers = databaseDrivers,
        lookup = lookup,
        credentials = keychain?.let(::KeychainCredentialStore) ?: UnavailableCredentialStore,
    )

/** Same as [iosPlatformServices] with an okio path (used by tests). */
@Suppress("LongParameterList") // One parameter per platform adapter; tests override some.
fun iosPlatformServicesAt(
    root: Path,
    version: String,
    build: String,
    diagnostics: DiagnosticsBridge = NoDiagnostics,
    clock: Clock = Clock { KotlinClock.System.now() },
    imagePixels: ImagePixelSource = ImagePixelSource { _, _ -> null },
    databaseDrivers: DatabaseDriverFactory = NativeDatabaseDriverFactory(),
    lookup: LookupPlatform = LookupPlatform(),
    credentials: CredentialStore = UnavailableCredentialStore,
): PlatformServices =
    PlatformServices(
        fileSystem = FileSystem.SYSTEM,
        locations = AppStorageLocations(root),
        clock = clock,
        freeSpace = FreeSpace { path -> iosFreeBytes(path) },
        appInfo =
            object : AppInfo {
                override val version = version
                override val build = build
                override val platform = Platform.IOS
                override val appId: String = NSBundle.mainBundle.bundleIdentifier.orEmpty()
            },
        databaseDrivers = databaseDrivers,
        imagePixels = imagePixels,
        diagnostics = diagnostics,
        backupExclusion = BackupExclusion { dir -> excludeFromBackup(dir) },
        lookup = lookup,
        // Shared with the Share Extension, which runs in its own process (feature 003 review M6).
        libraryLock = FileLibraryLock(root / "library.lock"),
        credentials = credentials,
        // iOS offers podcasts and blogs first (feature 005, research R15).
        supportsShows = true,
        // Feature 007: music albums from folders, in debug builds until both apps are done (T078).
        supportsMusicFolders = isDebugFramework(),
    )

/** Whether the core was built as a debug framework (the app's Debug configuration). */
@OptIn(ExperimentalNativeApi::class)
private fun isDebugFramework(): Boolean = kotlin.native.Platform.isDebugBinary

/** Sets `isExcludedFromBackup` on [dir] (iCloud and computer backups, Quick Start). */
@OptIn(ExperimentalForeignApi::class)
private fun excludeFromBackup(dir: Path) {
    val url = NSURL.fileURLWithPath(dir.toString())
    check(url.setResourceValue(true, forKey = NSURLIsExcludedFromBackupKey, error = null)) {
        "Couldn't exclude a MeTime folder from backup"
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun iosFreeBytes(path: Path): Long {
    var current: Path = path
    while (!FileSystem.SYSTEM.exists(current)) current = current.parent ?: break
    val attributes = NSFileManager.defaultManager.attributesOfFileSystemForPath(current.toString(), null)
    return (attributes?.get(NSFileSystemFreeSize) as? NSNumber)?.longLongValue ?: Long.MAX_VALUE
}

class NativeDatabaseDriverFactory : DatabaseDriverFactory {
    override fun open(
        db: Path,
        foreignKeys: Boolean,
    ): SqlDriver =
        NativeSqliteDriver(
            DatabaseConfiguration(
                name = db.name,
                version = 1,
                create = { },
                upgrade = { _, _, _ -> },
                journalMode = JournalMode.WAL,
                extendedConfig =
                    DatabaseConfiguration.Extended(
                        foreignKeyConstraints = foreignKeys,
                        basePath = db.parent.toString(),
                        busyTimeout = BUSY_TIMEOUT_MILLIS,
                    ),
            ),
        )
}

/**
 * Drivers that always fail to open: a fault double for the "couldn't start" path. Swift can't throw
 * a Kotlin exception, so it lives here. Only debug builds can select it (BuildOverrides, under
 * `#if DEBUG`); release code never references it.
 */
class FailingDatabaseDriverFactory : DatabaseDriverFactory {
    override fun open(
        db: Path,
        foreignKeys: Boolean,
    ): SqlDriver = error("The library couldn't be opened")
}
