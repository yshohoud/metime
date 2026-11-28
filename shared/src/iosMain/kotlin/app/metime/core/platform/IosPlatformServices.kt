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
import platform.Foundation.NSUserDomainMask
import kotlin.time.Clock as KotlinClock

/**
 * iOS adapters for the shared core (T032). Storage lives in the App Group container so future
 * extensions (Share Extension, widgets) share the library. Falls back to Application Support when
 * the App Group isn't available (for example in unit-test hosts).
 */
@OptIn(ExperimentalForeignApi::class)
fun iosPlatformServices(
    appGroupId: String,
    version: String,
    build: String,
    diagnostics: DiagnosticsBridge = NoDiagnostics,
    clock: Clock = Clock { KotlinClock.System.now() },
    imagePixels: ImagePixelSource = ImagePixelSource { _, _ -> null },
): PlatformServices {
    val manager = NSFileManager.defaultManager
    val container =
        manager.containerURLForSecurityApplicationGroupIdentifier(appGroupId)?.path
            ?: (
                NSSearchPathForDirectoriesInDomains(
                    NSApplicationSupportDirectory,
                    NSUserDomainMask,
                    true,
                ).first() as String
            )
    val root = container.toPath() / "metime"
    return iosPlatformServicesAt(root, version, build, diagnostics, clock, imagePixels)
}

/** Same as [iosPlatformServices] with an explicit storage root (used by tests). */
fun iosPlatformServicesAt(
    root: Path,
    version: String,
    build: String,
    diagnostics: DiagnosticsBridge = NoDiagnostics,
    clock: Clock = Clock { KotlinClock.System.now() },
    imagePixels: ImagePixelSource = ImagePixelSource { _, _ -> null },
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
        databaseDrivers = NativeDatabaseDriverFactory(),
        imagePixels = imagePixels,
        diagnostics = diagnostics,
    )

@OptIn(ExperimentalForeignApi::class)
private fun iosFreeBytes(path: Path): Long {
    var current: Path = path
    while (!FileSystem.SYSTEM.exists(current)) current = current.parent ?: break
    val attributes = NSFileManager.defaultManager.attributesOfFileSystemForPath(current.toString(), null)
    return (attributes?.get(NSFileSystemFreeSize) as? NSNumber)?.longLongValue ?: Long.MAX_VALUE
}

class NativeDatabaseDriverFactory : DatabaseDriverFactory {
    override fun open(db: Path): SqlDriver =
        NativeSqliteDriver(
            DatabaseConfiguration(
                name = db.name,
                version = 1,
                create = { },
                upgrade = { _, _, _ -> },
                journalMode = JournalMode.WAL,
                extendedConfig =
                    DatabaseConfiguration.Extended(
                        foreignKeyConstraints = true,
                        basePath = db.parent.toString(),
                    ),
            ),
        )
}
