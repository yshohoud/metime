package app.metime.core.fakes

import app.metime.core.platform.AppInfo
import app.metime.core.platform.AppStorageLocations
import app.metime.core.platform.Clock
import app.metime.core.platform.DatabaseDriverFactory
import app.metime.core.platform.DiagnosticsBridge
import app.metime.core.platform.DiagnosticsConfig
import app.metime.core.platform.FreeSpace
import app.metime.core.platform.ImagePixelSource
import app.metime.core.platform.LibraryLock
import app.metime.core.platform.LookupPlatform
import app.metime.core.platform.PictureProcessor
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

/** The bytes of `shared/src/commonTest/resources/<path>` (fixtures; tests never fetch them). */
fun testResource(path: String): ByteArray = testFileSystem.read(testResourcesDir() / path) { readByteArray() }

/** Where commonTest's resources are on this platform. */
expect fun testResourcesDir(): Path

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
    override val appId: String = "com.example.metime",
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

/**
 * Pictures for kept-picture tests: input starting with "IMG" decodes, and the "card" output is the
 * input with a "JPEG:" prefix; anything else can't be decoded.
 */
class FakePictureProcessor : PictureProcessor {
    val calls = mutableListOf<Int>()

    override fun cardJpeg(
        encoded: ByteArray,
        maxSide: Int,
    ): ByteArray? {
        calls += maxSide
        return if (encoded.decodeToString().startsWith("IMG")) "JPEG:".encodeToByteArray() + encoded else null
    }
}

/** A library lock a test can hold exclusively, as the app does while it opens the library. */
class FakeLibraryLock : LibraryLock {
    var heldExclusively = false

    override fun <T> exclusive(block: () -> T): T = block()

    /** Shared holds not yet let go. */
    var sharedHolds = 0
        private set

    override fun tryShared(): AutoCloseable? {
        if (heldExclusively) return null
        sharedHolds++
        return AutoCloseable { sharedHolds-- }
    }
}

/** All fakes combined, rooted in a fresh temp directory. */
@Suppress("LongParameterList") // One optional fake per platform service.
class TestPlatformServices(
    val root: Path = newTestRoot(),
    val clock: FakeClock = FakeClock(),
    val freeSpace: FakeFreeSpace = FakeFreeSpace(),
    val appInfo: FakeAppInfo = FakeAppInfo(),
    val imagePixels: FakeImagePixels = FakeImagePixels(),
    val diagnostics: FakeDiagnosticsBridge = FakeDiagnosticsBridge(),
    val drivers: DatabaseDriverFactory = testDriverFactory(),
    val fileSystem: FileSystem = testFileSystem,
    val pictures: FakePictureProcessor = FakePictureProcessor(),
    val hasSystemLinkPreview: Boolean = false,
    val libraryLock: FakeLibraryLock = FakeLibraryLock(),
    val credentials: FakeCredentialStore = FakeCredentialStore(),
    val supportsShows: Boolean = true,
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
            lookup = LookupPlatform(pictures, hasSystemLinkPreview),
            libraryLock = libraryLock,
            credentials = credentials,
            supportsShows = supportsShows,
        )
    val locations: AppStorageLocations get() = services.locations
}
