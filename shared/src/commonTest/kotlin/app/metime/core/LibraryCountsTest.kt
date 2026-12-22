package app.metime.core

import app.metime.core.fakes.LibraryFixtures
import app.metime.core.fakes.TestPlatformServices
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** `AppCore.libraryCounts()` reports what the open library holds. */
class LibraryCountsTest {
    private val platform = TestPlatformServices()
    private val core = AppCore(platform.services)

    @AfterTest
    fun tearDown() = core.close()

    @Test
    fun emptyLibraryHasNoRows() =
        runTest {
            assertIs<StartupState.Ready>(core.start())
            assertEquals(TableCounts(), core.libraryCounts())
        }

    @Test
    fun countsEveryTable() =
        runTest {
            assertIs<StartupState.Ready>(core.start())
            LibraryFixtures.populate(core, platform.clock, items = 12)
            core.settings.setCrashReports(enabled = false, consentedAt = null)
            assertEquals(
                TableCounts(
                    items = 12,
                    notes = 12,
                    playlists = 2,
                    playlistEntries = 12,
                    engagementEvents = 12,
                    settings = 1,
                ),
                core.libraryCounts(),
            )
        }
}
