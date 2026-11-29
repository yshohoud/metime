package app.metime.core.fakes

import app.metime.core.platform.AppInfo
import app.metime.core.platform.AppStorageLocations
import app.metime.core.platform.Clock
import app.metime.core.platform.DatabaseDriverFactory
import app.metime.core.platform.DiagnosticsBridge
import app.metime.core.platform.DiagnosticsConfig
import app.metime.core.platform.FreeSpace
import app.metime.core.platform.ImagePixelSource
import app.metime.core.platform.Platform
import app.metime.core.platform.PlatformServices
import okio.FileSystem
import okio.Path
import kotlin.time.Duration
import kotlin.time.Instant

/** Real file system for tests: SQLite needs real files. Each test gets its own temp root. */
expect val testFileSystem: FileSystem

/** A fresh, empty directory under the system temp dir. */
expect fun newTestRoot(): Path

/** The platform's real SQLite driver factory. */
expect fun testDriverFactory(): DatabaseDriverFactory

class FakeClock(
    var current: Instant = Instant.fromEpochMilliseconds(1_764_000_000_000),
) : Clock {
    /** Added to [current] after every read, to simulate time passing during long work. */
    var autoAdvance: Duration = Duration.ZERO

    override fun now(): Instant {
        val value = current
        current += autoAdvance
        return value
    }

    fun advance(by: Duration) {
        current += by
    }
}

class FakeFreeSpace(
    var bytes: Long = 10L * 1024 * 1024 * 1024,
) : FreeSpace {
    override fun freeBytes(path: Path): Long = bytes
}

class FakeAppInfo(
    override val version: String = "0.1.0",
    override val build: String = "1",
    override val platform: Platform = Platform.ANDROID,
) : AppInfo

class FakeImagePixels(
    var result: IntArray? = null,
) : ImagePixelSource {
    override fun pixels(
        image: ByteArray,
        maxSize: Int,
    ): IntArray? = result
}

/** Records every call so tests can prove nothing starts without consent (FR-024, SC-008). */
class FakeDiagnosticsBridge : DiagnosticsBridge {
    val calls = mutableListOf<String>()
    var lastConfig: DiagnosticsConfig? = null

    /** The core has no network code; any SDK start counts as a potential network attempt. */
    val networkAttempts: Int get() = calls.count { it.startsWith("start") }

    override fun start(config: DiagnosticsConfig) {
        lastConfig = config
        calls += "start(crash=${config.crashReports}, usage=${config.usageDiagnostics})"
    }

    override fun stop() {
        lastConfig = null
        calls += "stop"
    }
}

/** All fakes combined, rooted in a fresh temp directory. */
class TestPlatformServices(
    val root: Path = newTestRoot(),
    val clock: FakeClock = FakeClock(),
    val freeSpace: FakeFreeSpace = FakeFreeSpace(),
    val appInfo: FakeAppInfo = FakeAppInfo(),
    val imagePixels: FakeImagePixels = FakeImagePixels(),
    val diagnostics: FakeDiagnosticsBridge = FakeDiagnosticsBridge(),
    val drivers: DatabaseDriverFactory = testDriverFactory(),
    val fileSystem: FileSystem = testFileSystem,
) {
    val services: PlatformServices =
        PlatformServices(
            fileSystem = fileSystem,
            locations = AppStorageLocations(root),
            clock = clock,
            freeSpace = freeSpace,
            appInfo = appInfo,
            databaseDrivers = drivers,
            imagePixels = imagePixels,
            diagnostics = diagnostics,
        )
    val locations: AppStorageLocations get() = services.locations
}
