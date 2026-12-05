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
            val id = added()
            t.platform.credentials.entries[id] = StoredCredentials("slow.example.com", Credentials("u", "p"))
            t.core.connection.database.feedShowQueries
                .setSignIn(0, 1, 0, id)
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
            assertEquals(
                moved,
                t.core.connection.database.feedShowQueries
                    .selectById(id)
                    .executeAsOne()
                    .feed_url,
            )
            assertTrue(id !in t.platform.credentials.entries)
            assertTrue(
                t.core.shows
                    .show(id)!!
                    .needsSignIn,
            )
            assertEquals(id, (t.core.shows.add(moved) as AddResult.AlreadyThere).itemId, "found at its new address")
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
