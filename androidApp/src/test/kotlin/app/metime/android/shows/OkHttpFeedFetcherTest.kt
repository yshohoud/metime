package app.metime.android.shows

import app.metime.core.shows.FeedFetch
import app.metime.core.shows.FeedFetchFailure
import app.metime.core.shows.FeedResponse
import app.metime.core.shows.FetchPurpose
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit
import kotlin.system.measureTimeMillis

/** T081 (contracts/feed-fetch.md "How"): the Android fetcher sends exactly what the core planned. */
class OkHttpFeedFetcherTest {
    private val server = MockWebServer()
    private val fetcher = OkHttpFeedFetcher("1.2.3", allowLocalAddresses = true)

    @Before
    fun setUp() = server.start()

    @After
    fun tearDown() = server.close()

    private fun fetch(
        path: String,
        authorization: String? = null,
        host: String? = null,
        maxBytes: Long = 1_000,
    ) = FeedFetch(
        showId = "s",
        url = server.url(path).toString(),
        purpose = FetchPurpose.FEED,
        maxBytes = maxBytes,
        accept = "application/rss+xml",
        ifNoneMatch = "\"v1\"",
        authorization = authorization,
        authorizationHost = host,
    )

    @Test
    fun aStoppedCheckStopsItsRequestAtOnce() =
        runBlocking {
            // T099 review: a request blocked on a slow server went on for up to 30 s after MeTime left.
            server.enqueue(
                MockResponse
                    .Builder()
                    .headersDelay(20, TimeUnit.SECONDS)
                    .body("<rss/>")
                    .build(),
            )
            val job = launch(Dispatchers.Default) { fetcher.fetch(fetch("/slow.xml")) }
            delay(300)
            val took = measureTimeMillis { job.cancelAndJoin() }
            assertTrue("took $took ms", took < 2_000)
        }

    @Test
    fun aPlainRequestCarriesNothingAboutTheUser() =
        runBlocking {
            server.enqueue(
                MockResponse
                    .Builder()
                    .body("<rss/>")
                    .addHeader("ETag", "\"v2\"")
                    .build(),
            )
            val body = fetcher.fetch(fetch("/feed.xml")) as FeedResponse.Body
            assertEquals(200, body.status)
            assertEquals("\"v2\"", body.etag)
            val sent = server.takeRequest()
            assertEquals("MeTime/1.2.3", sent.headers["User-Agent"])
            assertEquals("\"v1\"", sent.headers["If-None-Match"])
            assertNull(sent.headers["Cookie"])
            assertNull(sent.headers["Referer"])
            assertNull(sent.headers["Authorization"])
        }

    @Test
    fun credentialsGoOnlyToTheirHostAndNeverAcrossARedirect() =
        runBlocking {
            val host = server.hostName
            // Another name for the same server: credentials must not follow the redirect there.
            val other = if (host == "localhost") "127.0.0.1" else "localhost"
            val elsewhere =
                server
                    .url("/moved.xml")
                    .newBuilder()
                    .host(other)
                    .build()
            server.enqueue(
                MockResponse
                    .Builder()
                    .code(301)
                    .addHeader("Location", elsewhere.toString())
                    .build(),
            )
            server.enqueue(MockResponse.Builder().body("<rss/>").build())
            val origin = "$host:${server.port}"
            val body =
                fetcher.fetch(
                    fetch("/feed.xml", authorization = "Basic eA==", host = origin),
                ) as FeedResponse.Body
            assertEquals("Basic eA==", server.takeRequest().headers["Authorization"])
            assertNull("no credentials to $other", server.takeRequest().headers["Authorization"])
            assertTrue(body.permanentRedirect)
            assertEquals(elsewhere.toString(), body.finalUrl)
        }

    /** Invariant 23: never to another port on the same host (US6 review). */
    @Test
    fun credentialsNeverGoToAnotherPortOnTheSameHost() =
        runBlocking {
            MockWebServer().use { other ->
                other.start()
                other.enqueue(MockResponse.Builder().body("<rss/>").build())
                val elsewhere =
                    other
                        .url("/moved.xml")
                        .newBuilder()
                        .host(server.hostName)
                        .build()
                server.enqueue(
                    MockResponse
                        .Builder()
                        .code(302)
                        .addHeader("Location", elsewhere.toString())
                        .build(),
                )
                val origin = "${server.hostName}:${server.port}"
                fetcher.fetch(fetch("/feed.xml", authorization = "Basic eA==", host = origin))
                assertEquals("Basic eA==", server.takeRequest().headers["Authorization"])
                assertNull("no credentials to port ${other.port}", other.takeRequest().headers["Authorization"])
            }
        }

    /** A validator or header OkHttp can't send is left out, not thrown on every check (US6 review). */
    @Test
    fun aValueThatCantBeSentIsLeftOutInsteadOfCrashing() =
        runBlocking {
            server.enqueue(MockResponse.Builder().body("<rss/>").build())
            val planned =
                fetch(
                    "/feed.xml",
                    authorization = "Digest username=\"J\u00fcrgen\"",
                    host = "${server.hostName}:${server.port}",
                ).copy(ifNoneMatch = "\"caf\u00e9-1\"", ifModifiedSince = "Mon, 01 Dec 2025 06:00:00 GMT")
            assertTrue(fetcher.fetch(planned) is FeedResponse.Body)
            val sent = server.takeRequest()
            assertNull(sent.headers["If-None-Match"])
            assertNull(sent.headers["Authorization"])
            assertEquals("Mon, 01 Dec 2025 06:00:00 GMT", sent.headers["If-Modified-Since"])
        }

    @Test
    fun aTemporaryRedirectIsNotAMove() =
        runBlocking {
            server.enqueue(
                MockResponse
                    .Builder()
                    .code(302)
                    .addHeader("Location", "/b.xml")
                    .build(),
            )
            server.enqueue(MockResponse.Builder().body("<rss/>").build())
            assertFalse((fetcher.fetch(fetch("/a.xml")) as FeedResponse.Body).permanentRedirect)
        }

    @Test
    fun aChallengeComesBackForTheCore() =
        runBlocking {
            server.enqueue(
                MockResponse
                    .Builder()
                    .code(401)
                    .addHeader("WWW-Authenticate", "Basic realm=\"x\"")
                    .build(),
            )
            val body = fetcher.fetch(fetch("/private.xml")) as FeedResponse.Body
            assertEquals(401, body.status)
            assertEquals(listOf("Basic realm=\"x\""), body.wwwAuthenticate)
        }

    @Test
    fun aBodyIsReadToTheCapThenClosed() =
        runBlocking {
            server.enqueue(MockResponse.Builder().body("x".repeat(5_000)).build())
            val body = fetcher.fetch(fetch("/big.xml", maxBytes = 100)) as FeedResponse.Body
            assertTrue(body.truncated)
            assertEquals(100, body.bytes.size)
        }

    @Test
    fun moreThanFiveRedirectsAreRefused() =
        runBlocking {
            repeat(6) {
                server.enqueue(
                    MockResponse
                        .Builder()
                        .code(302)
                        .addHeader("Location", "/r$it")
                        .build(),
                )
            }
            assertEquals(FeedResponse.Failure(FeedFetchFailure.BLOCKED_REDIRECT), fetcher.fetch(fetch("/start")))
        }

    @Test
    fun httpIsRefusedOutsideTheTestServer() =
        runBlocking {
            val strict = OkHttpFeedFetcher("1", allowLocalAddresses = false)
            val outcome = strict.fetch(fetch("/feed.xml").copy(url = "http://example.com/feed.xml"))
            assertEquals(FeedResponse.Failure(FeedFetchFailure.INSECURE), outcome)
            val local = strict.fetch(fetch("/feed.xml"))
            assertEquals(FeedResponse.Failure(FeedFetchFailure.INSECURE), local)
        }
}
