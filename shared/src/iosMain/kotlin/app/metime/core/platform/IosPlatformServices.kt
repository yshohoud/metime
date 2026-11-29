package app.metime.core.platform

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.native.NativeSqliteDriver
import co.touchlab.sqliter.DatabaseConfiguration
import co.touchlab.sqliter.JournalMode
import kotlinx.cinterop.ExperimentalForeignApi
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSystemFreeSize
import platform.Foundation.NSNumber
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.NSUserDomainMask
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Clock as KotlinClock

/**
 * Where MeTime keeps its data on iOS (T032): the App Group container, so future extensions (Share
 * Extension, widgets) share the library. Falls back to Application Support when the App Group
 * isn't available, for example in unsigned simulator builds.
 */
@OptIn(ExperimentalForeignApi::class)
fun iosStorageRoot(appGroupId: String): String {
    val container =
        NSFileManager.defaultManager.containerURLForSecurityApplicationGroupIdentifier(appGroupId)?.path
            ?: (
                NSSearchPathForDirectoriesInDomains(
                    NSApplicationSupportDirectory,
                    NSUserDomainMask,
                    true,
                ).first() as String
            )
    return (container.toPath() / "metime").toString()
}

/** The system clock shifted by [offsetMillis] (0 in release builds; the debug menu can move it). */
fun offsetSystemClock(offsetMillis: Long): Clock = Clock { KotlinClock.System.now() + offsetMillis.milliseconds }

/** iOS adapters for the shared core, rooted at [root] (see [iosStorageRoot]). */
fun iosPlatformServices(
    root: String,
    version: String,
    build: String,
    clock: Clock,
    diagnostics: DiagnosticsBridge,
    databaseDrivers: DatabaseDriverFactory,
): PlatformServices =
    iosPlatformServicesAt(root.toPath(), version, build, diagnostics, clock, databaseDrivers = databaseDrivers)

/** Same as [iosPlatformServices] with an okio path (used by tests). */
fun iosPlatformServicesAt(
    root: Path,
    version: String,
    build: String,
    diagnostics: DiagnosticsBridge = NoDiagnostics,
    clock: Clock = Clock { KotlinClock.System.now() },
    imagePixels: ImagePixelSource = ImagePixelSource { _, _ -> null },
    databaseDrivers: DatabaseDriverFactory = NativeDatabaseDriverFactory(),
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
            },
        databaseDrivers = databaseDrivers,
        imagePixels = imagePixels,
        diagnostics = diagnostics,
        backupExclusion = BackupExclusion { dir -> excludeFromBackup(dir) },
    )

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
