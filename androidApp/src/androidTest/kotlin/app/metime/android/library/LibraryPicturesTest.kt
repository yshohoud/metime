package app.metime.android.library

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.metime.android.MainActivity
import app.metime.android.shell.TestApp
import app.metime.core.feed.NewItem
import app.metime.core.library.model.ItemKind
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/**
 * T020: pictures come only from each item's own address, only for cards on or near the screen, with
 * no cookies, referrer or identifiers; failures show the placeholder; pictures seen once show
 * offline; erasing mid-download leaves no picture behind (FR-009, FR-009a, FR-018, SC-005).
 */
@RunWith(AndroidJUnit4::class)
class LibraryPicturesTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val server = MockWebServer()
    private val requests = CopyOnWriteArrayList<RecordedRequest>()
    private var scenario: ActivityScenario<MainActivity>? = null

    private val jpeg: ByteArray by lazy {
        val bitmap = Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(200, 60, 40)) }
        ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    }

    private val gzippedZeros: ByteArray by lazy {
        val out = ByteArrayOutputStream()
        java.util.zip
            .GZIPOutputStream(out)
            .use { gzip -> repeat(GZIP_MB) { gzip.write(ByteArray(1024 * 1024)) } }
        out.toByteArray()
    }

    @Before
    fun setUp() {
        TestApp.freshInstall()
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    requests += request
                    val path = request.url.encodedPath
                    return when {
                        path.startsWith("/ok/") -> MockResponse.Builder().body(Buffer().write(jpeg)).build()
                        path.startsWith("/big/") ->
                            MockResponse.Builder().body(Buffer().write(ByteArray(BIG_BYTES))).build()
                        // About 20 KB on the wire, 20 MB once inflated.
                        path.startsWith("/gzip/") ->
                            MockResponse
                                .Builder()
                                .addHeader("Content-Encoding", "gzip")
                                .body(Buffer().write(gzippedZeros))
                                .build()
                        path.startsWith("/chunked/") ->
                            MockResponse.Builder().chunkedBody(Buffer().write(ByteArray(BIG_BYTES)), CHUNK).build()
                        path.startsWith("/slow/") ->
                            MockResponse
                                .Builder()
                                .body(
                                    Buffer().write(jpeg),
                                ).bodyDelay(SLOW_SECONDS, TimeUnit.SECONDS)
                                .build()
                        else -> MockResponse.Builder().code(404).build()
                    }
                }
            }
        server.start()
    }

    @After
    fun tearDown() {
        scenario?.close()
        server.close()
        TestApp.freshInstall()
    }

    private fun addItems(
        count: Int,
        path: (Int) -> String,
    ) = runBlocking {
        val core = TestApp.app.session.value.core
        repeat(count) {
            core.items.add(
                NewItem(
                    ItemKind.Video,
                    "youtube",
                    "https://example.com/watch/$it",
                    "Picture test $it",
                    server.url(path(it)).toString(),
                    60,
                ),
            )
        }
    }

    private fun open() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntil(
            TIMEOUT_MS,
        ) { compose.onAllNodes(hasTestTag("library_feed")).fetchSemanticsNodes().isNotEmpty() }
    }

    private val pictureShown = SemanticsMatcher("picture shown") { it.config.getOrNull(PictureShownKey) == true }

    private fun shownCount() = compose.onAllNodes(pictureShown).fetchSemanticsNodes().size

    @Test
    fun onlyCardsOnOrNearTheScreenRequestPictures() {
        addItems(60) { "/ok/$it.jpg" }
        open()
        compose.waitUntil(TIMEOUT_MS) { shownCount() > 0 }
        Thread.sleep(SETTLE_MS)
        assertTrue("requests: ${requests.size}", requests.size in 1..MAX_NEAR_SCREEN)
    }

    @Test
    fun requestsCarryNoCookiesReferrerOrIdentifiers() {
        addItems(3) { "/ok/$it.jpg" }
        open()
        compose.waitUntil(TIMEOUT_MS) { shownCount() > 0 }
        assertTrue(requests.isNotEmpty())
        requests.forEach { request ->
            val names =
                request.headers
                    .names()
                    .map { it.lowercase() }
                    .toSet()
            assertTrue("headers: $names", names.all { it in ALLOWED_HEADERS })
            assertEquals("MeTime", request.headers["User-Agent"])
        }
    }

    @Test
    fun missingOrOversizedPicturesKeepThePlaceholder() {
        addItems(2) { if (it == 0) "/missing/$it.jpg" else "/big/$it.jpg" }
        open()
        compose.waitUntil(TIMEOUT_MS) { requests.size >= 2 }
        Thread.sleep(SETTLE_MS)
        assertEquals(0, shownCount())
    }

    @Test
    fun compressedOrChunkedBodiesOverTheLimitAreRefusedAndNotCached() {
        addItems(2) { if (it == 0) "/gzip/$it.jpg" else "/chunked/$it.jpg" }
        open()
        compose.waitUntil(TIMEOUT_MS) { requests.size >= 2 }
        Thread.sleep(SETTLE_MS)
        assertEquals(0, shownCount())
        val images = File(TestApp.app.filesDir, "metime/cache/images")
        val cachedBytes = images.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        assertTrue("cached $cachedBytes bytes", cachedBytes < BIG_BYTES)
    }

    @Test
    fun picturesSeenOnceStillShowOffline() {
        addItems(1) { "/ok/$it.jpg" }
        open()
        compose.waitUntil(TIMEOUT_MS) { shownCount() == 1 }
        scenario?.close()
        server.close()
        // A new session has an empty memory cache, so the picture must come from the disk cache.
        runBlocking { TestApp.app.restartCore().await() }
        open()
        compose.waitUntil(TIMEOUT_MS) { shownCount() == 1 }
    }

    @Test
    fun erasingWhileAPictureDownloadsLeavesNoPictureBehind() {
        addItems(1) { "/slow/$it.jpg" }
        open()
        compose.waitUntil(TIMEOUT_MS) { requests.isNotEmpty() }
        runBlocking { TestApp.app.eraseAll().await() }
        Thread.sleep((SLOW_SECONDS + 2) * 1_000)
        val images = File(TestApp.app.filesDir, "metime/cache/images")
        val cached = images.walkTopDown().filter { it.isFile && !it.name.startsWith("journal") }.toList()
        assertFalse("cached after erase: $cached", cached.isNotEmpty())
        assertEquals(0, shownCount())
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
        const val SETTLE_MS = 2_000L
        const val MAX_NEAR_SCREEN = 20
        const val BIG_BYTES = 6 * 1024 * 1024
        const val SLOW_SECONDS = 4L
        const val GZIP_MB = 20
        const val CHUNK = 64 * 1024
        val ALLOWED_HEADERS = setOf("host", "connection", "accept-encoding", "user-agent", "accept")
    }
}
