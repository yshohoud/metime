package app.metime.core.shows

import app.metime.core.shows.ShowsTestSupport.Companion.body
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

/** T019 (contracts/shows-api.md FeedChecks, contracts/feed-fetch.md F1, research R7, R11). */
class ShowRefresherTest {
    private val t = ShowsTestSupport()
    private val feed = "https://slow.example.com/feed.xml"

    @AfterTest
    fun tearDown() = t.close()

    private suspend fun added(): String {
        t.serve(feed, "cases/rss-podcast.xml", etag = "\"v1\"")
        return assertIs<AddResult.Added>(t.core.shows.add(feed)).itemId.also { t.nextOutcome() }
    }

    /** A show added with a user and password in its address: the app keeps them for its host. */
    private suspend fun addedWithSignIn(): String {
        t.serve(feed, "cases/rss-podcast.xml", etag = "\"v1\"")
        val id =
            assertIs<AddResult.Added>(t.core.shows.add("https://u:p@slow.example.com/feed.xml")).itemId.also {
                t.nextOutcome()
            }
        val stored =
            t.platform.credentials.entries
                .getValue(id)
        assertEquals("slow.example.com", stored.host)
        assertEquals(Credentials("u", "p"), stored.credentials)
        val show = t.core.shows.show(id)!!
        assertTrue(show.hasCredentials)
        assertFalse(show.needsSignIn)
        return id
    }

    private suspend fun check(id: String): CheckStatus.Done {
        t.core.feedChecks.refresh(id)
        val outcome = t.nextOutcome().outcome
        val status =
            real {
                t.core.feedChecks
                    .status(id)
                    .first { it is CheckStatus.Done } as CheckStatus.Done
            }
        assertEquals(outcome, status.outcome)
        return status
    }

    @Test
    fun addingReadsTheFeedAndStoresTheShow() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val id = added()
            val show = t.core.shows.show(id)!!
            assertEquals("Slow Mornings", show.title)
            assertEquals(ShowType.PODCAST, show.type)
            assertEquals(5, show.episodeCount)
            assertEquals(1, show.newCount, "only the newest is new on the first fill (FR-033)")
            assertEquals("slow.example.com", show.feedHost)
            assertEquals(CheckOutcome.OK, show.lastOutcome)
            val first = t.requests.single()
            assertEquals(FeedChecks.ACCEPT_FEED, first.accept)
            assertEquals(FeedParser.MAX_BYTES, first.maxBytes)
            assertNull(first.ifNoneMatch)
            val episodes =
                t.core.shows
                    .episodes(id)
                    .episodes
            assertEquals(
                listOf("Episode 3: Coffee & quiet", "Episode 2", "Episode 1"),
                episodes.take(3).map { it.title },
            )
        }

    @Test
    fun aCheckSendsTheValidatorsAndA304ChangesOnlyTheTime() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val id = added()
            t.responses[feed] = { body(feed, ByteArray(0), status = 304) }
            t.platform.clock.advance((60_000).milliseconds)
            val done = check(id)
            assertEquals(CheckOutcome.NOT_MODIFIED, done.outcome)
            assertEquals("\"v1\"", t.requests.last().ifNoneMatch)
            val show = t.core.shows.show(id)!!
            assertEquals(CheckOutcome.NOT_MODIFIED, show.lastOutcome)
            assertEquals(5, show.episodeCount)
            assertTrue(show.lastCheckedAt!! > show.lastSuccessAt!!)
        }

    @Test
    fun outcomesOfFailedChecks() {
        fun outcome(r: FeedResponse) = FeedAnswers.outcomeOf(r)
        val u = "https://a.example/f"
        assertEquals(CheckOutcome.GONE, outcome(body(u, ByteArray(0), status = 404)))
        assertEquals(CheckOutcome.GONE, outcome(body(u, ByteArray(0), status = 410)))
        assertEquals(CheckOutcome.SERVER_ERROR, outcome(body(u, ByteArray(0), status = 503)))
        assertEquals(
            CheckOutcome.SIGN_IN_FAILED,
            outcome(body(u, ByteArray(0), status = 401, challenge = listOf("Basic realm=x"))),
        )
        assertEquals(CheckOutcome.TOO_LARGE, outcome(body(u, ByteArray(0), truncated = true)))
        assertEquals(CheckOutcome.INSECURE, outcome(body(u, ByteArray(0), finalUrl = "http://a.example/f")))
        assertEquals(CheckOutcome.INSECURE, outcome(FeedResponse.Failure(FeedFetchFailure.BLOCKED_REDIRECT)))
        assertEquals(CheckOutcome.NETWORK, outcome(FeedResponse.Failure(FeedFetchFailure.TIMEOUT)))
        assertEquals(CheckOutcome.NETWORK, outcome(FeedResponse.Offline))
        assertEquals(CheckOutcome.OK, outcome(body(u, ByteArray(0))))
    }

    @Test
    fun aFailedCheckKeepsEverythingAndSaysSo() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val id = added()
            t.responses[feed] = { body(feed, ByteArray(0), status = 500) }
            assertEquals(CheckOutcome.SERVER_ERROR, check(id).outcome)
            val show = t.core.shows.show(id)!!
            assertEquals(5, show.episodeCount)
            assertEquals(CheckOutcome.SERVER_ERROR, show.lastOutcome)
        }

    @Test
    fun notAFeedAnymoreIsReported() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val id = added()
            t.responses[feed] = { body(feed, "{}".encodeToByteArray(), contentType = "application/json") }
            assertEquals(CheckOutcome.NOT_A_FEED, check(id).outcome)
        }

    @Test
    fun a401MarksTheShowAsNeedingASignInAndStopsChecking() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val id = added()
            t.responses[feed] = { body(feed, ByteArray(0), status = 401, challenge = listOf("Basic realm=\"x\"")) }
            assertEquals(CheckOutcome.SIGN_IN_FAILED, check(id).outcome)
            assertTrue(
                t.core.shows
                    .show(id)!!
                    .needsSignIn,
            )
            val before = t.requests.size
            t.core.feedChecks.refresh(id)
            t.core.feedChecks.showOpened(id)
            pause()
            assertEquals(before, t.requests.size, "nothing is sent until the user signs in")
        }

    @Test
    fun aPermanentRedirectMovesTheFeedAndDropsCredentialsForAnotherHost() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val id = addedWithSignIn()
            val moved = "https://new.example.net/feed.xml"
            t.responses[feed] = {
                body(
                    feed,
                    app.metime.core.fakes
                        .testResource("feeds/cases/rss-podcast.xml"),
                    finalUrl = moved,
                    permanentRedirect = true,
                )
            }
            assertEquals(CheckOutcome.OK, check(id).outcome)
            assertEquals(moved, t.feedUrl(id))
            assertTrue(id !in t.platform.credentials.entries)
            assertTrue(
                t.core.shows
                    .show(id)!!
                    .needsSignIn,
            )
            assertEquals(id, (t.core.shows.add(moved) as AddResult.AlreadyThere).itemId, "found at its new address")
        }

    // ---- T058: when shows are checked (research R11, FR-060) ----

    @Test
    fun openingAShowAlwaysChecksItOncePerOpening() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val id = added()
            t.responses[feed] = { body(feed, ByteArray(0), status = 304) }
            t.core.feedChecks.showOpened(id)
            t.nextOutcome()
            assertEquals(2, t.requests.size, "checked although it was checked a moment ago")
            t.core.feedChecks.showOpened(id)
            t.nextOutcome()
            assertEquals(3, t.requests.size, "each opening checks")
        }

    @Test
    fun theLibraryChecksAShowAtMostOncePerFourHours() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val id = added()
            t.responses[feed] = { body(feed, ByteArray(0), status = 304) }
            t.platform.clock.advance((FeedChecks.STALE_MILLIS + 1).milliseconds)
            t.core.feedChecks.libraryShowing(setOf(id))
            t.nextOutcome()
            repeat(3) { t.core.feedChecks.libraryShowing(setOf(id)) }
            pause(300)
            assertEquals(2, t.requests.size, "scrolling past again doesn't check again")
            // The limit itself (US4 review): 4 h less a moment is still fresh, a moment past it isn't.
            assertEquals(4L * 60 * 60 * 1_000, FeedChecks.STALE_MILLIS)
            t.platform.clock.advance((FeedChecks.STALE_MILLIS - 1).milliseconds)
            t.core.feedChecks.libraryShowing(setOf(id))
            pause(300)
            assertEquals(2, t.requests.size, "checked 4 h ago less a moment: left alone")
            t.platform.clock.advance(2.milliseconds)
            t.core.feedChecks.libraryShowing(setOf(id))
            t.nextOutcome()
            assertEquals(3, t.requests.size, "a moment past 4 h: checked")
            t.core.feedChecks.libraryShowing(setOf("not-a-show"))
            pause(200)
            assertEquals(3, t.requests.size)
        }

    @Test
    fun theStatusGoesFromCheckingToDone() =
        runTest {
            t.start()
            val loop = t.runFetcher(backgroundScope)
            val id = added()
            loop.cancel()
            // The loop is driven by hand, so each status can be seen (no conflation, US4 review).
            t.core.feedChecks.refresh(id)
            val fetch = real { t.core.feedChecks.next()!! }
            assertIs<CheckStatus.Checking>(
                t.core.feedChecks
                    .status(id)
                    .first(),
            )
            t.core.feedChecks.complete(fetch, body(feed, ByteArray(0), status = 304))
            val done =
                assertIs<CheckStatus.Done>(
                    t.core.feedChecks
                        .status(id)
                        .first(),
                )
            assertEquals(CheckOutcome.NOT_MODIFIED, done.outcome)
        }

    @Test
    fun nothingIsCheckedOnceTheCoreIsClosed() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val id = added()
            t.core.close()
            t.core.feedChecks.showOpened(id)
            t.core.feedChecks.refresh(id)
            t.core.feedChecks.libraryShowing(setOf(id))
            pause(300)
            assertEquals(1, t.requests.size)
            assertTrue(
                t.core.feedChecks
                    .status(id)
                    .first() !is CheckStatus.Checking,
                "not left checking",
            )
            // A positive control (US4 review): opened again, the same loop checks, and nothing asked
            // while closed comes back.
            t.start()
            t.core.feedChecks.refresh(id)
            t.nextOutcome()
            pause(300)
            assertEquals(2, t.requests.size)
        }

    // ---- T059: moved feeds (data-model.md feed_show.feed_url) ----

    @Test
    fun aNewFeedUrlInTheFeedMovesTheShow() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val id = added()
            val moved = "https://feeds.example.com/slow.xml"
            val text =
                app.metime.core.fakes
                    .testResource("feeds/cases/rss-podcast.xml")
                    .decodeToString()
                    .replaceFirst("<channel>", "<channel><itunes:new-feed-url>$moved</itunes:new-feed-url>")
            t.responses[feed] = { body(feed, text.encodeToByteArray()) }
            assertEquals(CheckOutcome.OK, check(id).outcome)
            assertEquals(moved, t.feedUrl(id))
            assertEquals(id, (t.core.shows.add(moved) as AddResult.AlreadyThere).itemId, "found at its new address")
        }

    @Test
    fun aMoveOnTheSameHostKeepsTheSignIn() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val id = addedWithSignIn()
            val moved = "https://slow.example.com/podcast/feed.xml"
            t.responses[feed] = {
                body(
                    feed,
                    app.metime.core.fakes
                        .testResource("feeds/cases/rss-podcast.xml"),
                    finalUrl = moved,
                    permanentRedirect = true,
                )
            }
            assertEquals(CheckOutcome.OK, check(id).outcome)
            assertEquals(moved, t.feedUrl(id))
            assertTrue(id in t.platform.credentials.entries)
            val show = t.core.shows.show(id)!!
            assertFalse(show.needsSignIn)
            assertTrue(show.hasCredentials)
        }

    @Test
    fun aMoveToAnotherPortOfTheHostDropsTheSignIn() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val id = addedWithSignIn()
            val moved = "https://slow.example.com:8443/feed.xml"
            t.responses[feed] = {
                body(
                    feed,
                    app.metime.core.fakes
                        .testResource("feeds/cases/rss-podcast.xml"),
                    finalUrl = moved,
                    permanentRedirect = true,
                )
            }
            assertEquals(CheckOutcome.OK, check(id).outcome)
            assertEquals(moved, t.feedUrl(id))
            assertTrue(id !in t.platform.credentials.entries, "another port is another site (US4 review)")
            assertTrue(
                t.core.shows
                    .show(id)!!
                    .needsSignIn,
            )
        }

    @Test
    fun aDeletedShowIsNeverFetched() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val id = added()
            t.core.items.delete(id)
            val before = t.requests.size
            t.core.feedChecks.refresh(id)
            pause()
            assertEquals(before, t.requests.size)
            assertNull(t.core.shows.show(id))
        }

    @Test
    fun theLibraryChecksOnlyShowsNotCheckedForFourHours() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val id = added()
            t.core.feedChecks.libraryShowing(setOf(id))
            pause()
            assertEquals(1, t.requests.size, "just checked")
            t.platform.clock.advance((FeedChecks.STALE_MILLIS + 1).milliseconds)
            t.responses[feed] = { body(feed, ByteArray(0), status = 304) }
            t.core.feedChecks.libraryShowing(setOf(id))
            t.nextOutcome()
            assertEquals(2, t.requests.size)
        }

    @Test
    fun atMostFourRequestsAtOnceAndOneAtATimePerShow() =
        runTest {
            t.start()
            val loop = t.runFetcher(backgroundScope)
            val ids =
                (1..6).map { n ->
                    val url = "https://s$n.example.com/feed.xml"
                    t.serve(url, "cases/rss-podcast.xml")
                    assertIs<AddResult.Added>(t.core.shows.add(url)).itemId
                }
            loop.cancel()
            ids.forEach { t.core.feedChecks.refresh(it) }
            ids.forEach { t.core.feedChecks.refresh(it) } // Asked twice: still one request each.
            pause()
            val handed = mutableListOf<FeedFetch>()
            repeat(4) { handed += real { t.core.feedChecks.next()!! } }
            assertEquals(4, handed.map { it.showId }.toSet().size)
            val fifth = withContext(Dispatchers.Default) { withTimeoutOrNull(300) { t.core.feedChecks.next() } }
            assertNull(fifth, "a fifth waits until one completes")
            t.core.feedChecks.complete(handed[0], body(handed[0].url, ByteArray(0), status = 304))
            val next = real { t.core.feedChecks.next()!! }
            assertTrue(next.showId !in handed.map { it.showId })
        }
}
