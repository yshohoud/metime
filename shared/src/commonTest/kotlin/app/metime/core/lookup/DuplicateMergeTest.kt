package app.metime.core.lookup

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.capture.CaptureOutcome
import app.metime.core.capture.SharePayload
import app.metime.core.fakes.LibraryFixtures
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.fakes.exported
import app.metime.core.fakes.feedItem
import app.metime.core.fakes.feedItemOrNull
import app.metime.core.fakes.feedItems
import app.metime.core.fakes.testResource
import app.metime.core.fakes.watch
import app.metime.core.library.model.toRow
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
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

    /** A video whose player reports its place, so playing it saves progress in the app. */
    private val youtube = "https://www.youtube.com/watch?v=dQw4w9WgXcQ"

    private suspend fun share(text: String): String =
        assertIs<CaptureOutcome.Saved>(core.capture.capture(SharePayload(text = text))).itemId

    /** Runs the short link's lookup ([host]) to its own page, which redirects to [finalUrl]. */
    private suspend fun resolveShortLink(
        finalUrl: String,
        host: String = "vm.tiktok.com",
    ) {
        var request = core.lookups.due().single { it.url.contains(host) }
        while (request.step != LookupStep.OWN_PAGE) {
            request = core.lookups.complete(request, status(404)).next ?: error("no own-page step")
        }
        core.lookups.complete(request, ok("<title>A video</title>", finalUrl = finalUrl))
    }

    /** The one due lookup matching [which]; the others handed out with it are handed back. */
    private suspend fun takeDue(which: (LookupRequest) -> Boolean): LookupRequest {
        val (taken, others) = core.lookups.due().partition(which)
        others.forEach { core.lookups.skippedOffline(it) }
        return taken.single()
    }

    /** There is no notes API in the app yet: a note is the one thing written directly. */
    private fun addNote(
        n: Int,
        itemId: String,
    ) = core.connection.database.noteQueries
        .insert(LibraryFixtures.note(n, itemId).toRow())

    /** Runs [first] and every step after it, answering each with [answer], until the lookup ends. */
    private suspend fun runToEnd(
        first: LookupRequest,
        answer: (LookupRequest) -> FetchResponse,
    ) {
        var request: LookupRequest? = first
        while (request != null) request = core.lookups.complete(request, answer(request)).next
    }

    /**
     * Saves an older short link and a newer full YouTube link whose lookup ends with [fullAnswer],
     * then resolves the short link to that video with a page that names no title, so the merged
     * item's title is the one the merge chose. Returns the short link's id and its title before.
     */
    private suspend fun mergeAfterTheFullLinksLookup(
        fullAnswer: (LookupRequest) -> FetchResponse,
    ): Pair<String, String> {
        assertIs<StartupState.Ready>(core.start())
        val short = share("https://t.co/abc123")
        val shortTitle = core.feedItem(short).title
        platform.clock.advance(Duration.parse("1d"))
        val full = share(youtube)
        runToEnd(takeDue { it.itemId == full }, fullAnswer)
        var request = takeDue { it.itemId == short }
        while (request.step != LookupStep.OWN_PAGE) {
            request = core.lookups.complete(request, status(404)).next ?: error("no own-page step")
        }
        core.lookups.complete(request, ok("""<meta property="og:site_name" content="YouTube">""", finalUrl = youtube))
        assertEquals(listOf(short), core.feedItems().map { it.id }, "merged into the older short link")
        return short to shortTitle
    }

    /** A lookup that found the item's details ends done: a merge hands those details to the kept item. */
    @Test
    fun aMergedItemWhoseLookupFoundItsDetailsHandsThemOver() =
        runTest {
            val (short, _) =
                mergeAfterTheFullLinksLookup { request ->
                    FetchResponse.Body(
                        request.url,
                        200,
                        "application/json",
                        testResource("lookup/youtube-oembed.json"),
                        false,
                    )
                }
            assertEquals(
                "Rick Astley - Never Gonna Give You Up (Official Video) (4K Remaster)",
                core.feedItem(short).title,
            )
        }

    /** A lookup that found nothing ends failed: a merge then keeps the kept item's own details. */
    @Test
    fun aMergedItemWhoseLookupFailedLeavesTheKeptItemsDetails() =
        runTest {
            val (short, shortTitle) =
                mergeAfterTheFullLinksLookup { request ->
                    FetchResponse.Body(request.url, 404, "text/html", ByteArray(0), false)
                }
            assertEquals(shortTitle, core.feedItem(short).title)
        }

    @Test
    fun aShortLinkToAnItemAlreadySavedIsMergedIntoIt() =
        runTest {
            assertIs<StartupState.Ready>(core.start())
            val older = share("First time $youtube")
            // The older item's own lookup is run to its end, so only the short link's is waiting.
            core.lookups.due().forEach {
                runToEnd(
                    it,
                ) { request -> ok("<title>A video</title>", finalUrl = request.url) }
            }
            // Played a moment after saving, so its history has an order.
            platform.clock.advance(Duration.parse("1s"))
            core.watch(older, 40, length = 300)
            assertEquals(40, core.exported().item(older).progressSeconds)
            addNote(1, older)
            platform.clock.advance(Duration.parse("2h"))
            val newer = share("Again, short https://t.co/abc123")
            addNote(2, newer)
            val newerSavedAt = core.feedItem(newer).savedAt

            resolveShortLink(youtube, host = "t.co")

            val shown = core.feedItems().single()
            assertEquals(older, shown.id, "the older item is kept")
            assertEquals(newerSavedAt, shown.savedAt, "the later save time")
            val exported = core.exported()
            val item = exported.item(older)
            assertEquals(40, item.progressSeconds)
            assertEquals("First time\n\nAgain, short", item.sharedText)
            assertEquals(2, exported.eventTypes(older).count { it == "saved" }, "both saves count")
            assertEquals(2, item.notes.size, "both notes kept")
            // The newer item is gone, not just marked deleted: its history and lookups went with it.
            assertNull(exported.itemOrNull(newer))
            assertNull(exported.deleted(newer))
            assertEquals(emptyList(), exported.events(newer))
            assertTrue(core.waitingLookups(platform.clock).none { it.itemId == newer })
        }

    @Test
    fun withoutAMatchTheShortLinkTakesItsFullIdentity() =
        runTest {
            assertIs<StartupState.Ready>(core.start())
            val id = share("https://vm.tiktok.com/ZMabc123/")
            resolveShortLink(video)
            // It is now that video: sharing its full link finds it.
            val again = assertIs<CaptureOutcome.AlreadySaved>(core.capture.capture(SharePayload(text = video)))
            assertEquals(id, again.itemId)
        }

    /**
     * Batch 7 review: when the short link is the older item, the newer one merged into it still
     * hands over its progress, details and kept picture; nothing it had is lost.
     */
    @Test
    fun aNewerItemMergedIntoAnOlderShortLinkHandsOverEverything() =
        runTest {
            assertIs<StartupState.Ready>(core.start())
            val short = share("https://t.co/abc123")
            platform.clock.advance(Duration.parse("1d"))
            val full = share(youtube)
            // The full link's details are found, and its picture kept.
            val details = takeDue { it.itemId == full }
            core.lookups.complete(
                details,
                FetchResponse.Body(
                    details.url,
                    200,
                    "application/json",
                    testResource("lookup/youtube-oembed.json"),
                    false,
                ),
            )
            val picture = takeDue { it.itemId == full && it.step == LookupStep.KEEP_PICTURE }
            core.lookups.complete(
                picture,
                FetchResponse.Body(picture.url, 200, "image/jpeg", "IMG-full".encodeToByteArray(), false),
            )
            core.watch(full, 90, length = 120)
            val left = core.lookups.due()
            assertEquals(listOf(short), left.map { it.itemId }, "only the short link's lookup is left to run")
            left.forEach { core.lookups.skippedOffline(it) }

            resolveShortLink(youtube, host = "t.co")

            assertEquals(listOf(short), core.feedItems().map { it.id }, "the older item is kept")
            val item = core.exported().item(short)
            assertEquals(90, item.progressSeconds)
            assertEquals("in_progress", item.state)
            assertEquals(120, item.durationSeconds)
            assertTrue("\"picture_kept\":true" in item.metadata.toString(), "the kept picture came along")
            assertNotNull(core.feedItem(short).keptPicturePath)
            assertTrue(platform.services.fileSystem.exists(KeptPictures(platform.services).path(short)))
            assertNull(core.feedItemOrNull(full))
        }
}
