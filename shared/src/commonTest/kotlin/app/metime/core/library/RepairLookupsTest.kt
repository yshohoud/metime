package app.metime.core.library

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.capture.CaptureOutcome
import app.metime.core.capture.SharePayload
import app.metime.core.fakes.LibraryFixtures
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.fakes.feedItems
import app.metime.core.lookup.LookupStep
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Feature 003 review M2: after a repair, every live item still waiting for details has a queued lookup. */
class RepairLookupsTest {
    private val platform = TestPlatformServices()
    private val cores = mutableListOf<AppCore>()

    @AfterTest
    fun tearDown() = cores.forEach { it.close() }

    @Test
    fun itemsWaitingForDetailsAreQueuedAgainAfterARepair() =
        runTest {
            val first = AppCore(platform.services).also { cores += it }
            assertIs<StartupState.Ready>(first.start())
            // Shared first, so their rows sit early in the file, away from the damaged last pages.
            val saved =
                (0 until 20).map {
                    assertIs<CaptureOutcome.Saved>(
                        first.capture.capture(SharePayload(text = "https://example.com/saved/$it")),
                    ).itemId
                }
            LibraryFixtures.populate(first, platform.clock, items = 60)
            first.close()
            LibraryFixtures.damageDataPages(platform.services.fileSystem, platform.locations.libraryDb)

            val repaired = AppCore(platform.services).also { cores += it }
            assertIs<StartupState.LibraryRecovered>(repaired.start())
            // The shared items still waiting for their details (none was looked up) that the Library shows.
            val shown = repaired.feedItems().map { it.id }.toSet()
            val waiting = saved.filter { it in shown }
            assertTrue(waiting.isNotEmpty(), "some waiting items survive the damage")
            val due = repaired.lookups.due(limit = 100)
            waiting.forEach { id ->
                assertTrue(
                    due.any { it.itemId == id && it.step != LookupStep.KEEP_PICTURE },
                    "item $id has its lookup queued",
                )
            }
        }
}
