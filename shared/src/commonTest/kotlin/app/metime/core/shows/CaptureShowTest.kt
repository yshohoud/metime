package app.metime.core.shows

import app.metime.core.capture.CaptureOutcome
import app.metime.core.capture.SharePayload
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
    private val db get() = t.core.connection.database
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
                    val queries = links.core.connection.database
                    assertEquals(
                        ItemKind.Link.raw,
                        queries.contentItemQueries
                            .selectById(id)
                            .executeAsOne()
                            .kind,
                        url,
                    )
                    assertNull(queries.feedShowQueries.selectById(id).executeAsOneOrNull())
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
            val item = db.contentItemQueries.selectById(id).executeAsOne()
            assertEquals(ItemKind.Show.raw, item.kind)
            assertEquals("show:https://slow.example.com/feed.xml", item.identity_key)
            val show = db.feedShowQueries.selectById(id).executeAsOne()
            assertEquals(ShowType.PENDING.raw, show.show_type)
            assertEquals(feed, show.feed_url)
            assertNull(show.pending_lookup)
            assertNull(db.detailsLookupQueries.forItem(id).executeAsOneOrNull(), "a show has no page lookup")

            t.serve(feed, "cases/rss-podcast.xml")
            t.core.feedChecks.libraryShowing(setOf(id))
            assertEquals(CheckOutcome.OK, t.nextOutcome().outcome)
            assertEquals(
                ShowType.PODCAST,
                t.core.shows
                    .show(id)
                    ?.type,
            )
            assertEquals(
                "Slow Mornings",
                db.contentItemQueries
                    .selectById(id)
                    .executeAsOne()
                    .title,
            )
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
                "apple_podcasts:1234567890",
                db.feedShowQueries
                    .selectById(id)
                    .executeAsOne()
                    .pending_lookup,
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
            val show = db.feedShowQueries.selectById(id).executeAsOne()
            assertNull(show.pending_lookup)
            assertEquals(feed, show.feed_url, "upgraded to https")
            assertEquals(
                "show:https://slow.example.com/feed.xml",
                db.contentItemQueries
                    .selectById(id)
                    .executeAsOne()
                    .identity_key,
            )
            val source =
                db.contentItemQueries
                    .selectById(id)
                    .executeAsOne()
                    .source
            assertEquals("rss", source, "as if added in the app")
            assertEquals(
                ShowType.PODCAST,
                t.core.shows
                    .show(id)
                    ?.type,
            )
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
            assertNull(db.contentItemQueries.selectById(id).executeAsOneOrNull(), "the repeat is gone, not hidden")
            val kept = db.contentItemQueries.selectById(followed).executeAsOne()
            assertNull(kept.deleted_at)
            assertEquals(sharedAt, kept.saved_at, "moved up")
            assertTrue(kept.shared_text.orEmpty().contains("Recommended by Sam"), "what was shared with it stays")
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
            assertEquals(
                final,
                db.feedShowQueries
                    .selectById(followed)
                    .executeAsOne()
                    .feed_url,
            )
            val id = shared(feed)
            t.core.feedChecks.showOpened(id)
            assertEquals(CheckOutcome.OK, t.nextOutcome().outcome)
            assertNull(db.contentItemQueries.selectById(id).executeAsOneOrNull())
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
            assertEquals(
                final,
                db.feedShowQueries
                    .selectById(id)
                    .executeAsOne()
                    .feed_url,
            )
            assertEquals(
                "show:$final",
                db.contentItemQueries
                    .selectById(id)
                    .executeAsOne()
                    .identity_key,
            )
            // Added in the app later at either address: the same show.
            assertEquals(id, assertIs<AddResult.AlreadyThere>(t.core.shows.add(final)).itemId)
        }

    private fun savedEvents(itemId: String) =
        db.engagementEventQueries
            .listByItem(itemId)
            .executeAsList()
            .count { it.type == "saved" }

    @Test
    fun anAppleLookupWithoutAFeedSaysSoAndKeepsTheItem() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val id = shared(apple)
            t.responses[lookup] = { body(lookup, """{"resultCount":0,"results":[]}""".encodeToByteArray()) }
            t.core.feedChecks.showOpened(id)
            assertEquals(CheckOutcome.NOT_A_FEED, t.nextOutcome().outcome)
            assertEquals(
                "apple_podcasts:1234567890",
                db.feedShowQueries
                    .selectById(id)
                    .executeAsOne()
                    .pending_lookup,
            )
            assertEquals(
                ItemKind.Show.raw,
                db.contentItemQueries
                    .selectById(id)
                    .executeAsOne()
                    .kind,
            )
        }

    @Test
    fun offlineTheShowWaitsWithItsAddress() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val id = shared(feed)
            t.responses[feed] = { FeedResponse.Offline }
            t.core.feedChecks.showOpened(id)
            t.nextOutcome()
            val show = db.feedShowQueries.selectById(id).executeAsOne()
            assertEquals(ShowType.PENDING.raw, show.show_type)
            assertNull(show.last_checked_at, "offline isn't a check (research R11)")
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
