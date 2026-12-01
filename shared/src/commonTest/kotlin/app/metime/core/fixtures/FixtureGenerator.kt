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
    /** Items in each schema fixture (every table populated), for migration tests (T102). */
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
        addSharingRows(core)
        core.settings.setCrashReports(enabled = false, consentedAt = null)
        core.close()
        copyOut(platform, target)
    }

    /**
     * Schema v2 data (feature 003), so the next migration's fixture test covers it: an item marked as
     * deleted, items saved by sharing (shared text and sharing app), and queued lookups.
     */
    private fun addSharingRows(core: AppCore) {
        val driver = core.connection.driver
        val item = { n: Int -> LibraryFixtures.item(n, longTitle = false).id }
        listOf(
            "UPDATE content_item SET deleted_at = 1764500000000 WHERE id = '${item(3)}'",
            // A deleted item may share its link with a live one: the state the partial index allows.
            "UPDATE content_item SET deleted_at = 1764500000000, url = (SELECT url FROM content_item WHERE id = " +
                "'${item(6)}'), identity_key = (SELECT identity_key FROM content_item WHERE id = '${item(6)}') " +
                "WHERE id = '${item(7)}'",
            "UPDATE content_item SET shared_text = 'Watch this', shared_from_app = 'youtube', " +
                "shared_from_basis = 'reported' WHERE id = '${item(1)}'",
            "UPDATE content_item SET shared_from_app = 'android:com.example.reader', " +
                "shared_from_basis = 'inferred' WHERE id = '${item(2)}'",
            "INSERT INTO details_lookup (item_id, purpose, attempts, next_attempt_at, last_outcome, created_at, " +
                "updated_at) VALUES ('${item(
                    4,
                )}', 'details', 2, 1764500300000, 'timeout', 1764500000000, 1764500000000)",
            "INSERT INTO details_lookup (item_id, purpose, attempts, next_attempt_at, last_outcome, created_at, " +
                "updated_at) VALUES ('${item(
                    5,
                )}', 'keep_picture', 0, 1764500000000, NULL, 1764500000000, 1764500000000)",
        ).forEach { driver.execute(null, it, 0) }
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
