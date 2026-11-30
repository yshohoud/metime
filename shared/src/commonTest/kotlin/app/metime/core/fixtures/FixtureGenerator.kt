package app.metime.core.fixtures

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.fakes.LibraryFixtures
import app.metime.core.fakes.TestPlatformServices
import okio.Path

/**
 * Builds fixture databases (T034). Test-only: nothing here ships in release builds
 * (Constitution X). Debug builds get the sample library as a bundled file (T051, T052).
 */
object FixtureGenerator {
    /** Schema-v1 fixture with every table populated, for migration tests (T102). */
    const val V1_ITEMS = 25

    /** The sample library used for performance checks and debug menus. */
    const val SAMPLE_ITEMS = 10_000

    suspend fun generate(
        target: Path,
        items: Int,
    ) {
        val platform = TestPlatformServices()
        val core = AppCore(platform.services)
        check(core.start() is StartupState.Ready)
        LibraryFixtures.populate(core.connection, items, longTitles = false)
        core.settings.setCrashReports(enabled = false, consentedAt = null)
        core.close()
        copyOut(platform, target)
    }

    /** The varied sample library (feature 002 research.md R12), saved relative to [newestSavedAt]. */
    suspend fun generateSample(
        target: Path,
        newestSavedAt: Long,
    ) {
        val platform = TestPlatformServices()
        val core = AppCore(platform.services)
        check(core.start() is StartupState.Ready)
        SampleLibrary.populate(core.connection, SAMPLE_ITEMS, newestSavedAt)
        core.settings.setCrashReports(enabled = false, consentedAt = null)
        core.close()
        copyOut(platform, target)
    }

    private fun copyOut(
        platform: TestPlatformServices,
        target: Path,
    ) {
        val fs = platform.services.fileSystem
        target.parent?.let { fs.createDirectories(it) }
        fs.delete(target, mustExist = false)
        fs.copy(platform.locations.libraryDb, target)
    }
}
