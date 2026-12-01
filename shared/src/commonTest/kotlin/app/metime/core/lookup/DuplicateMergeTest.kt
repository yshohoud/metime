package app.metime.core.lookup

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.capture.CaptureOutcome
import app.metime.core.capture.SharePayload
import app.metime.core.fakes.LibraryFixtures
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.library.model.toDomain
import app.metime.core.library.model.toRow
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration

/**
 * T086 (research.md R5, SC-003): a short link that turns out to be an item already saved is merged
 * into it: the older item stays with everything both had, and nothing is lost.
 */
class DuplicateMergeTest {
    private val platform = TestPlatformServices()
    private val core = AppCore(platform.services)

    @AfterTest
    fun tearDown() = core.close()

    private val video = "https://www.tiktok.com/@someone/video/7234567890123456789"

    private suspend fun share(text: String): String =
        assertIs<CaptureOutcome.Saved>(core.capture.capture(SharePayload(text = text))).itemId

    /** Runs the short link's lookup to its own page, which redirects to [finalUrl]. */
    private suspend fun resolveShortLink(finalUrl: String) {
        var request = core.lookups.due().single { it.url.contains("vm.tiktok.com") }
        while (request.step != LookupStep.OWN_PAGE) {
            request = core.lookups.complete(request, status(404)).next ?: error("no own-page step")
        }
        core.lookups.complete(request, ok("<title>A video</title>", finalUrl = finalUrl))
    }

    private fun live() =
        core.connection.database.contentItemQueries
            .listBySavedAt(100, 0)
            .executeAsList()
            .map { it.toDomain() }
            .filter { it.deletedAt == null }

    @Test
    fun aShortLinkToAnItemAlreadySavedIsMergedIntoIt() =
        runTest {
            assertIs<StartupState.Ready>(core.start())
            val older = share("First time $video")
            core.connection.driver.execute(null, "UPDATE content_item SET progress_seconds = 40 WHERE id = ?", 1) {
                bindString(0, older)
            }
            core.connection.database.noteQueries
                .insert(LibraryFixtures.note(1, older).toRow())
            // The older item's own lookup is done, so only the short link's is waiting.
            core.lookups.due().forEach { core.lookups.complete(it, ok("<title>A video</title>", finalUrl = video)) }
            platform.clock.advance(Duration.parse("2h"))
            val newer = share("Again, short https://vm.tiktok.com/ZMabc123/")
            core.connection.database.noteQueries
                .insert(LibraryFixtures.note(2, newer).toRow())
            val newerSavedAt = live().single { it.id == newer }.savedAt

            resolveShortLink(video)

            val item = live().single()
            assertEquals(older, item.id, "the older item is kept")
            assertEquals(40, item.progressSeconds)
            assertEquals(newerSavedAt, item.savedAt, "the later save time")
            assertEquals("First time\n\nAgain, short", item.sharedText)
            val events =
                core.connection.database.engagementEventQueries
                    .listByItem(older)
                    .executeAsList()
            assertEquals(2, events.size, "both saves count")
            assertEquals(
                2,
                core.connection.database.noteQueries
                    .listByItem(older)
                    .executeAsList()
                    .size,
                "both notes kept",
            )
            assertEquals(0, core.lookupsFor(older).count { it.itemId == newer })
            assertEquals(
                null,
                core.connection.database.contentItemQueries
                    .selectById(newer)
                    .executeAsOneOrNull(),
            )
        }

    @Test
    fun withoutAMatchTheShortLinkTakesItsFullIdentity() =
        runTest {
            assertIs<StartupState.Ready>(core.start())
            val id = share("https://vm.tiktok.com/ZMabc123/")
            resolveShortLink(video)
            assertEquals("tiktok:7234567890123456789", live().single { it.id == id }.identityKey)
        }

    /**
     * Batch 7 review: when the short link is the older item, the newer one merged into it still
     * hands over its progress, details and kept picture; nothing it had is lost.
     */
    @Test
    fun aNewerItemMergedIntoAnOlderShortLinkHandsOverEverything() =
        runTest {
            assertIs<StartupState.Ready>(core.start())
            val short = share("https://vm.tiktok.com/ZMabc123/")
            platform.clock.advance(Duration.parse("1d"))
            val full = share(video)
            core.connection.driver.execute(
                null,
                "UPDATE content_item SET progress_seconds = 90, state = 'in_progress', title = 'Real title', " +
                    "duration_seconds = 120, enrichment_status = 'done' WHERE id = ?",
                1,
            ) { bindString(0, full) }
            core.lookups.keepShownPicture(full, "IMG-full".encodeToByteArray())
            // Only the short link's lookup is left to run.
            core.lookups
                .due() // Looking hands every due lookup out, so all are handed back.
                .forEach { core.lookups.skippedOffline(it) }
            core.connection.driver.execute(
                null,
                "DELETE FROM details_lookup WHERE item_id = ?",
                1,
            ) { bindString(0, full) }

            resolveShortLink(video)

            val item = live().single()
            assertEquals(short, item.id, "the older item is kept")
            assertEquals(90, item.progressSeconds)
            assertEquals("in_progress", item.state.raw)
            assertEquals(120, item.durationSeconds)
            assertTrue(Metadata.isPictureKept(item.metadata), "the kept picture came along")
            assertTrue(platform.services.fileSystem.exists(KeptPictures(platform.services).path(short)))
        }
}
