package app.metime.android.music

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.metime.android.lookup.OkHttpDetailsFetcher
import app.metime.core.lookup.FetchResponse
import app.metime.core.lookup.LookupRequest
import app.metime.core.lookup.LookupStep
import app.metime.core.music.MusicCoverRequest
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okio.Buffer
import okio.GzipSink
import okio.buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/**
 * The album cover requests' HTTP (feature 007 research R14, review H2 and L1): the server's
 * Retry-After is handed to the core, gzip is negotiated for covers only and capped once decoded,
 * and cancelling a lookup stops its request at once.
 */
@RunWith(AndroidJUnit4::class)
class MusicCoverHttpTest {
    private val server = MockWebServer()
    private val http = MusicCoverHttp("1.0", allowLocalAddresses = true)

    @Before
    fun setUp() = server.start()

    @After
    fun tearDown() = server.close()

    private fun json(maxBytes: Long = 512L * 1024) =
        MusicCoverRequest(server.url("/w/api.php").toString(), "application/json", maxBytes, picture = false)

    private fun busy(retryAfter: String) =
        MockResponse
            .Builder()
            .code(429)
            .addHeader("Retry-After", retryAfter)
            .build()

    @Test
    fun aRetryAfterInSecondsIsHandedToTheCore() =
        runBlocking {
            server.enqueue(busy("3600"))
            val body = http.fetch(json()) as FetchResponse.Body
            assertEquals(429, body.status)
            assertEquals(3_600L, body.retryAfterSeconds)
        }

    @Test
    fun aRetryAfterDateIsHandedToTheCoreInSeconds() =
        runBlocking {
            val format = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US)
            format.timeZone = TimeZone.getTimeZone("GMT")
            server.enqueue(busy(format.format(Date(System.currentTimeMillis() + TWO_HOURS_MS))))
            val seconds = (http.fetch(json()) as FetchResponse.Body).retryAfterSeconds ?: error("no Retry-After")
            assertTrue("about two hours: $seconds", seconds in 7_190L..7_200L)
        }

    @Test
    fun noRetryAfterMeansNone() =
        runBlocking {
            server.enqueue(MockResponse.Builder().code(503).build())
            assertEquals(null, (http.fetch(json()) as FetchResponse.Body).retryAfterSeconds)
        }

    private fun gzipped(text: String): Buffer {
        val out = Buffer()
        GzipSink(out).buffer().use { it.writeUtf8(text) }
        return out
    }

    @Test
    fun coverRequestsNegotiateGzipAndReadItDecoded() =
        runBlocking {
            server.enqueue(
                MockResponse
                    .Builder()
                    .addHeader("Content-Type", "application/json")
                    .addHeader("Content-Encoding", "gzip")
                    .body(gzipped("""{"query":{"search":[]}}"""))
                    .build(),
            )
            val body = http.fetch(json()) as FetchResponse.Body
            assertEquals("""{"query":{"search":[]}}""", body.bytes.decodeToString())
            assertEquals("gzip", server.takeRequest().headers["Accept-Encoding"])
        }

    @Test
    fun theByteCapCountsTheDecodedBody() =
        runBlocking {
            // A small download that unpacks to 2 MB is cut at the cap, as the core asked.
            server.enqueue(
                MockResponse
                    .Builder()
                    .addHeader("Content-Type", "application/json")
                    .addHeader("Content-Encoding", "gzip")
                    .body(gzipped("0".repeat(2 * 1024 * 1024)))
                    .build(),
            )
            val body = http.fetch(json(maxBytes = 1_000)) as FetchResponse.Body
            assertTrue(body.truncated)
            assertEquals(1_000, body.bytes.size)
        }

    @Test
    fun detailsLookupsStillAskForTheBodyAsItIs() =
        runBlocking {
            server.enqueue(
                MockResponse
                    .Builder()
                    .addHeader("Content-Type", "text/html")
                    .body("<html/>")
                    .build(),
            )
            OkHttpDetailsFetcher("1.0", allowLocalAddresses = true).fetch(
                LookupRequest("item", LookupStep.OWN_PAGE, server.url("/a").toString(), 1_000, "text/html", 1),
            )
            assertEquals("identity", server.takeRequest().headers["Accept-Encoding"])
        }

    @Test
    fun cancellingALookupStopsItsRequestAtOnce() =
        runBlocking {
            server.enqueue(
                MockResponse
                    .Builder()
                    .headersDelay(SLOW_SECONDS, TimeUnit.SECONDS)
                    .body("{}")
                    .build(),
            )
            val fetch = async(kotlinx.coroutines.Dispatchers.IO) { http.fetch(json()) }
            assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
            val started = System.nanoTime()
            fetch.cancelAndJoin()
            val millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
            assertTrue("cancelled after $millis ms", millis < 2_000)
        }

    private companion object {
        const val TWO_HOURS_MS = 2L * 60 * 60 * 1000
        const val SLOW_SECONDS = 8L
    }
}
