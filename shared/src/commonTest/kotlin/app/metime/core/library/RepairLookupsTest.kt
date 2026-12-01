package app.metime.core.library

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.capture.SharePayload
import app.metime.core.fakes.LibraryFixtures
import app.metime.core.fakes.TestPlatformServices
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
            LibraryFixtures.populate(first.connection, items = 60)
            repeat(5) { first.capture.capture(SharePayload(text = "https://example.com/saved/$it")) }
            first.close()
            LibraryFixtures.damageDataPages(platform.services.fileSystem, platform.locations.libraryDb)

            val repaired = AppCore(platform.services).also { cores += it }
            assertIs<StartupState.LibraryRecovered>(repaired.start())
            val db = repaired.connection.database
            val waiting =
                db.contentItemQueries
                    .listBySavedAt(1_000, 0)
                    .executeAsList()
                    .filter { it.enrichment_status == "pending" && it.deleted_at == null }
            assertTrue(waiting.isNotEmpty(), "some waiting items survive the damage")
            waiting.forEach { item ->
                assertTrue(
                    db.detailsLookupQueries
                        .forItem(item.id)
                        .executeAsList()
                        .any { it.purpose == "details" },
                    "item ${item.id} has its lookup queued",
                )
            }
        }
}
