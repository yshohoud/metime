package app.metime.core.shows

import app.metime.core.capture.CaptureOutcome
import app.metime.core.capture.SharePayload
import app.metime.core.fakes.exported
import app.metime.core.fakes.feedItem
import app.metime.core.fakes.feedItemOrNull
import app.metime.core.library.model.ItemKind
import app.metime.core.shows.ShowsTestSupport.Companion.body
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours

/**
 * T065 (spec US5, research R6, contracts/feed-fetch.md F3): a show shared to MeTime is saved at
 * once, with nothing sent before it's saved (Constitution II); its first check fills it in.
 */
class CaptureShowTest {
    private val t = ShowsTestSupport()
    private val feed = "https://slow.example.com/feed.xml"
    private val apple = "https://podcasts.apple.com/us/podcast/slow-mornings/id1234567890"
    private val lookup = "https://itunes.apple.com/lookup?id=1234567890&entity=podcast"

    @AfterTest
    fun tearDown() = t.close()

    @Test
    fun withoutShowsFeedsAndAppleLinksStayLinks() =
        runTest {
            val links =
                ShowsTestSupport(
                    app.metime.core.fakes
                        .TestPlatformServices(supportsShows = false),
                )
            try {
                links.start()
                for (url in listOf(feed, apple)) {
                    val id = assertIs<CaptureOutcome.Saved>(links.core.capture.capture(SharePayload(url = url))).itemId
                    val card = links.core.feedItem(id)
                    assertEquals(ItemKind.Link, card.kind, url)
                    assertNull(card.show, url)
                    assertNull(links.core.shows.show(id), url)
                    assertNull(
                        links.core
                            .exported()
                            .item(id)
                            .show,
                        url,
                    )
                }
            } finally {
                links.close()
            }
        }

    private suspend fun shared(url: String): String =
        assertIs<CaptureOutcome.Saved>(t.core.capture.capture(SharePayload(url = url), deadlineMillis = 700)).itemId

    @Test
    fun aSharedFeedIsSavedAtOnceAsAPendingShowAndFilledByItsFirstCheck() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val id = shared(feed)
            assertTrue(t.requests.isEmpty(), "nothing is sent to save it")
            assertEquals(ItemKind.Show, t.core.feedItem(id).kind)
            // Its identity is the show's feed: added in the app before any check, it's the same show.
            assertEquals(AddResult.AlreadyThere(id), t.core.shows.add(feed))
            assertTrue(t.requests.isEmpty(), "found without sending anything")
            assertEquals(
                ShowType.PENDING,
                t.core.shows
                    .show(id)
                    ?.type,
            )
            assertEquals(feed, t.feedUrl(id))
            assertNull(t.core.lookups.nextDueAt(), "a show has no page lookup")
            assertTrue(
                t.core.lookups
                    .due()
                    .none { it.itemId == id },
                "a show has no page lookup",
            )

            t.serve(feed, "cases/rss-podcast.xml")
            t.core.feedChecks.libraryShowing(setOf(id))
            assertEquals(CheckOutcome.OK, t.nextOutcome().outcome)
            assertEquals(listOf(FetchPurpose.FEED), t.requests.map { it.purpose }, "no Apple lookup to do")
            assertEquals(
                ShowType.PODCAST,
                t.core.shows
                    .show(id)
                    ?.type,
            )
            assertEquals("Slow Mornings", t.core.feedItem(id).title)
            assertTrue(
                t.core.shows
                    .episodes(id)
                    .episodes
                    .isNotEmpty(),
            )

            // Shared again, or added in the app: the same show.
            assertIs<CaptureOutcome.AlreadySaved>(t.core.capture.capture(SharePayload(url = feed)))
            assertEquals(id, assertIs<AddResult.AlreadyThere>(t.core.shows.add(feed)).itemId)
        }

    @Test
    fun anAppleShowLinkAsksApplesLookupThenReadsTheFeed() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val id = shared(apple)
            assertTrue(t.requests.isEmpty())
            assertEquals(
                ShowType.PENDING,
                t.core.shows
                    .show(id)
                    ?.type,
                "waiting for Apple's lookup",
            )

            t.responses[lookup] = {
                body(
                    lookup,
                    (
                        """{"resultCount":1,"results":[{"collectionName":"Slow Mornings",""" +
                            """"feedUrl":"http://slow.example.com/feed.xml"}]}"""
                    ).encodeToByteArray(),
                    contentType = "application/json",
                )
            }
            t.serve(feed, "cases/rss-podcast.xml")
            t.core.feedChecks.showOpened(id)
            t.nextOutcome()
            assertEquals(CheckOutcome.OK, t.nextOutcome().outcome, "the feed is read straight after the lookup")
            assertEquals(listOf(FetchPurpose.APPLE_LOOKUP, FetchPurpose.FEED), t.requests.map { it.purpose })
            assertEquals(lookup, t.requests.first().url)
            assertNull(t.requests.first().authorization)
            assertEquals(feed, t.feedUrl(id), "upgraded to https")
            // Its identity is now the feed: added in the app at that address, it's the same show.
            assertEquals(AddResult.AlreadyThere(id), t.core.shows.add(feed))
            assertEquals(
                "rss",
                t.core
                    .feedItem(id)
                    .source.key,
                "as if added in the app",
            )
            assertEquals(
                "rss",
                t.core
                    .exported()
                    .item(id)
                    .source,
            )
            assertEquals(
                ShowType.PODCAST,
                t.core.shows
                    .show(id)
                    ?.type,
            )
            // The lookup is done: the next check reads the feed straight away.
            t.requests.clear()
            t.core.feedChecks.showOpened(id)
            t.nextOutcome()
            assertEquals(listOf(FetchPurpose.FEED), t.requests.map { it.purpose }, "Apple isn't asked again")
        }

    @Test
    fun anAppleLinkToAShowAlreadyFollowedBecomesThatShow() =
        runTest {
            t.start().runFetcher(backgroundScope)
            t.serve(feed, "cases/rss-podcast.xml")
            val followed = assertIs<AddResult.Added>(t.core.shows.add(feed)).itemId
            t.nextOutcome()
            t.platform.clock.advance(1.hours)
            val sharedAt =
                t.platform.clock.current
                    .toEpochMilliseconds()
            val id =
                assertIs<CaptureOutcome.Saved>(
                    t.core.capture.capture(SharePayload(url = apple, text = "Recommended by Sam $apple")),
                ).itemId
            t.responses[lookup] = {
                body(lookup, """{"results":[{"feedUrl":"https://slow.example.com/feed.xml"}]}""".encodeToByteArray())
            }
            t.core.feedChecks.showOpened(id)
            assertEquals(CheckOutcome.OK, t.nextOutcome().outcome)
            assertGone(id, "the repeat is gone, not hidden")
            val kept = t.core.feedItem(followed)
            assertEquals(sharedAt, kept.savedAt, "moved up")
            assertTrue(
                t.core
                    .exported()
                    .item(followed)
                    .sharedText
                    .orEmpty()
                    .contains("Recommended by Sam"),
                "what was shared with it stays",
            )
            assertEquals(1, savedEvents(followed), "the share's saved event is its history now (invariant 6)")
            assertEquals(1, t.requests.count { it.purpose == FetchPurpose.FEED }, "nothing more to read")
        }

    /** US5 review H1: a show is its feed after redirects, however it came in (FR-014). */
    @Test
    fun aSharedFeedThatRedirectsToAShowAlreadyFollowedBecomesThatShow() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val final = "https://cdn.slow.example.com/feed.xml"
            val bytes =
                app.metime.core.fakes
                    .testResource("feeds/cases/rss-podcast.xml")
            t.responses[feed] = { body(feed, bytes, finalUrl = final) } // A 302: not a move.
            val followed = assertIs<AddResult.Added>(t.core.shows.add(feed)).itemId
            t.nextOutcome()
            assertEquals(final, t.feedUrl(followed))
            val id = shared(feed)
            t.core.feedChecks.showOpened(id)
            assertEquals(CheckOutcome.OK, t.nextOutcome().outcome)
            assertGone(id, "the repeat is gone")
            assertEquals(1, savedEvents(followed), "the share's saved event moved to it")
        }

    @Test
    fun aSharedFeedThatRedirectsTakesItsFinalAddress() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val final = "https://cdn.slow.example.com/feed.xml"
            val bytes =
                app.metime.core.fakes
                    .testResource("feeds/cases/rss-podcast.xml")
            t.responses[feed] = { body(feed, bytes, finalUrl = final) }
            val id = shared(feed)
            t.core.feedChecks.showOpened(id)
            assertEquals(CheckOutcome.OK, t.nextOutcome().outcome)
            assertEquals(final, t.feedUrl(id))
            // Its identity is the final address: added in the app later there, or shared again, the same show.
            assertEquals(id, assertIs<AddResult.AlreadyThere>(t.core.shows.add(final)).itemId)
            assertEquals(
                id,
                assertIs<CaptureOutcome.AlreadySaved>(t.core.capture.capture(SharePayload(url = final))).itemId,
            )
        }

    private suspend fun savedEvents(itemId: String) =
        t.core
            .exported()
            .eventTypes(itemId)
            .count { it == "saved" }

    /** Gone, not hidden: the Library doesn't show it and the export has neither it nor its history. */
    private suspend fun assertGone(
        id: String,
        message: String,
    ) {
        assertNull(t.core.feedItemOrNull(id), message)
        val exported = t.core.exported()
        assertNull(exported.itemOrNull(id), message)
        assertNull(exported.deleted(id), message)
        assertTrue(exported.events(id).isEmpty(), message)
    }

    @Test
    fun anAppleLookupWithoutAFeedSaysSoAndKeepsTheItem() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val id = shared(apple)
            t.responses[lookup] = { body(lookup, """{"resultCount":0,"results":[]}""".encodeToByteArray()) }
            t.core.feedChecks.showOpened(id)
            assertEquals(CheckOutcome.NOT_A_FEED, t.nextOutcome().outcome)
            assertEquals(ItemKind.Show, t.core.feedItem(id).kind)
            // Still waiting for Apple's lookup: opened again, Apple is asked again.
            t.requests.clear()
            t.core.feedChecks.showOpened(id)
            assertEquals(CheckOutcome.NOT_A_FEED, t.nextOutcome().outcome)
            assertEquals(listOf(lookup), t.requests.map { it.url })
            assertEquals(FetchPurpose.APPLE_LOOKUP, t.requests.single().purpose)
        }

    @Test
    fun offlineTheShowWaitsWithItsAddress() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val id = shared(feed)
            t.responses[feed] = { FeedResponse.Offline }
            t.core.feedChecks.showOpened(id)
            t.nextOutcome()
            val show = t.core.shows.show(id)!!
            assertEquals(ShowType.PENDING, show.type)
            assertNull(show.lastCheckedAt, "offline isn't a check (research R11)")
            assertEquals(feed, t.feedUrl(id))
            assertNull(
                t.core
                    .exported()
                    .item(id)
                    .show
                    ?.lastCheckedAt,
            )
            t.serve(feed, "cases/rss-podcast.xml")
            t.core.feedChecks.libraryShowing(setOf(id))
            assertEquals(CheckOutcome.OK, t.nextOutcome().outcome, "filled in once it can be read")
        }

    @Test
    fun aSharedFeedThatNeedsASignInAsksWhenFirstOpened() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val id = shared(feed)
            t.responses[feed] = { body(feed, ByteArray(0), status = 401, challenge = listOf("Basic realm=\"x\"")) }
            t.core.feedChecks.showOpened(id)
            assertEquals(CheckOutcome.SIGN_IN_FAILED, t.nextOutcome().outcome)
            assertTrue(
                t.core.shows
                    .show(id)!!
                    .needsSignIn,
                "scenario 5.4",
            )
        }
}
