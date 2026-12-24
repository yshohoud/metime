package app.metime.android.privacy

import android.net.TrafficStats
import android.os.Process
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.testing.TestListenableWorkerBuilder
import app.metime.android.MainActivity
import app.metime.android.lookup.DetailsLookupWorker
import app.metime.android.open.OpenTestItems
import app.metime.android.share.LibraryRows
import app.metime.android.share.ShareTestServer
import app.metime.android.shell.TestApp
import app.metime.android.support.FakeFeedServer
import app.metime.core.capture.SharePayload
import app.metime.core.library.model.ItemKind
import app.metime.core.music.ScanReason
import app.metime.core.shows.AddResult
import app.metime.core.shows.TestFeedAddresses
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * T075, SC-008 (Constitution III v2.0): with both privacy settings off, walking every screen sends
 * nothing off the device; with the defaults, only the diagnostics SDK is asked to start. A share
 * asks only its own site (feature 003 T037).
 */
@RunWith(AndroidJUnit4::class)
class NoNetworkTrafficTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun setUp() = TestApp.freshInstall()

    @After
    fun tearDown() {
        scenario?.close()
        TestApp.freshInstall()
    }

    @Test
    fun theDefaultsAskOnlyForDiagnostics() {
        assertTrue("diagnostics are on by default", TestApp.app.diagnostics.wasStartRequested)
    }

    @Test
    fun aFullWalkWithBothOffSendsNothing() {
        runBlocking {
            TestApp.app.session.value.core.settings.run {
                setCrashReports(false, null)
                setUsageDiagnostics(false, null)
            }
            TestApp.app.restartCore().await()
        }
        val uid = Process.myUid()
        val before = TrafficStats.getUidTxBytes(uid)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntil(
            TIMEOUT_MS,
        ) { compose.onAllNodes(hasTestTag("empty_library")).fetchSemanticsNodes().isNotEmpty() }
        for (area in listOf("playlists", "insights", "settings", "library")) {
            compose.onNodeWithTag("nav_$area").performClick()
            compose.waitForIdle()
        }
        compose.onNodeWithTag("nav_settings").performClick()
        for (tag in listOf("row_storage", "row_version", "row_support")) {
            compose.onNode(hasScrollAction()).performScrollToNode(hasTestTag(tag))
        }
        compose.onNode(hasScrollAction()).performScrollToNode(hasTestTag("row_licenses"))
        // The row's click action, not a screen tap: a row at the edge can sit under a bar.
        compose.onNodeWithTag("row_licenses").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        // Give anything asynchronous time to try.
        Thread.sleep(SETTLE_MS)

        // Checked even in builds with no DSN, which could never send anything (T154).
        assertFalse("the diagnostics SDK was asked to start", TestApp.app.diagnostics.wasStartRequested)
        assertEquals("bytes sent by the app", 0L, TrafficStats.getUidTxBytes(uid) - before)
    }

    /** SC-005: the sample library's pictures are bundled, so walking the Library sends nothing. */
    @Test
    fun walkingTheSampleLibraryWithBothOffSendsNothing() {
        // The sample replaces the library and its settings, so turn both off afterwards.
        TestApp.sampleLibrary()
        runBlocking {
            TestApp.app.session.value
                .awaitStarted()
            TestApp.app.session.value.core.settings.run {
                setCrashReports(false, null)
                setUsageDiagnostics(false, null)
            }
            TestApp.app.restartCore().await()
        }
        val uid = Process.myUid()
        val before = TrafficStats.getUidTxBytes(uid)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntil(
            TIMEOUT_MS,
        ) { compose.onAllNodes(hasTestTag("library_feed")).fetchSemanticsNodes().isNotEmpty() }
        repeat(SWIPES) { compose.onNodeWithTag("library_feed").performTouchInput { swipeUp() } }
        Thread.sleep(SETTLE_MS)
        assertFalse("the diagnostics SDK was asked to start", TestApp.app.diagnostics.wasStartRequested)
        assertEquals("bytes sent by the app", 0L, TrafficStats.getUidTxBytes(uid) - before)
    }

    /** Feature 006 T060 (FR-053, SC-007): making, filling, reordering and deleting playlists sends nothing. */
    @Test
    fun playlistsSendNothing() {
        TestApp.sampleLibrary()
        val core =
            runBlocking {
                TestApp.app.session.value
                    .awaitStarted()
                TestApp.app.session.value.core.settings.run {
                    setCrashReports(false, null)
                    setUsageDiagnostics(false, null)
                }
                TestApp.app.restartCore().await()
                TestApp.app.session.value
                    .also { it.awaitStarted() }
                    .core
            }
        if (!core.supportsPlaylists) return
        val uid = Process.myUid()
        val before = TrafficStats.getUidTxBytes(uid)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntil(
            TIMEOUT_MS,
        ) { compose.onAllNodes(hasTestTag("library_feed")).fetchSemanticsNodes().isNotEmpty() }
        val playlistId =
            runBlocking {
                val id =
                    (
                        core.playlists.create("Quiet") as app.metime.core.playlists.PlaylistCreateResult.Created
                    ).playlistId
                LibraryRows.items(TestApp.app).take(3).forEach {
                    core.playlists.add(
                        id,
                        app.metime.core.playlists.PlaylistTarget
                            .Item(it.id),
                    )
                }
                id
            }
        compose.onNodeWithTag("nav_playlists").performClick()
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodes(hasTestTag("playlist_$playlistId")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("playlist_$playlistId").performClick()
        compose.waitForIdle()
        runBlocking {
            val entries = core.playlists.entries(playlistId, null, 10).entries
            core.playlists.move(playlistId, entries.first().id, 2)
            core.playlists.remove(playlistId, entries.last().id)
            core.playlists.delete(playlistId)
        }
        Thread.sleep(SETTLE_MS)
        assertFalse("the diagnostics SDK was asked to start", TestApp.app.diagnostics.wasStartRequested)
        assertEquals("bytes sent by the app", 0L, TrafficStats.getUidTxBytes(uid) - before)
    }

    /**
     * Feature 004 T036 (FR-050, SC-006): browsing a Library of web, YouTube and Facebook items loads
     * no page, player or embed. These items have no pictures, so the only requests the Library may
     * make (card pictures, invariant 20) don't arise, and nothing at all is sent.
     */
    @Test
    fun browsingItemsLoadsNoPagePlayerOrEmbed() {
        runBlocking {
            TestApp.app.session.value.core.settings.run {
                setCrashReports(false, null)
                setUsageDiagnostics(false, null)
            }
            TestApp.app.restartCore().await()
        }
        val ids =
            listOf(
                OpenTestItems.add("https://example.com/article"),
                OpenTestItems.add("https://www.youtube.com/watch?v=dQw4w9WgXcQ", "youtube", ItemKind.Video),
                OpenTestItems.add("https://www.facebook.com/someone/posts/pfbid0abc", "facebook", ItemKind.Link),
            )
        val uid = Process.myUid()
        val before = TrafficStats.getUidTxBytes(uid)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        // A card, not just the feed: the feed shows while its first page is still loading.
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodes(hasTestTag("feed_item_${ids.last()}")).fetchSemanticsNodes().isNotEmpty()
        }
        // To each card without a swipe: on a list this short a swipe overscrolls, and the stretch
        // keeps drawing frames, so closing the activity never sees the app idle (a hung run on CI).
        for (id in ids) {
            compose.onNodeWithTag("library_feed").performScrollToKey(id)
            compose.onNodeWithTag("feed_item_$id").assertExists()
        }
        Thread.sleep(SETTLE_MS)
        assertEquals("bytes sent by the app", 0L, TrafficStats.getUidTxBytes(uid) - before)
    }

    /**
     * Feature 003 T037 (SC-007, FR-020): with both off, a share's lookup asks only the share's own
     * site, for its page and its picture, with no cookies or referrer.
     */
    @Test
    fun aShareAsksOnlyItsOwnSite() {
        val site = ShareTestServer().apply { start() }
        try {
            runBlocking {
                TestApp.app.session.value.core.settings.run {
                    setCrashReports(false, null)
                    setUsageDiagnostics(false, null)
                }
                TestApp.app.restartCore().await()
                TestApp.app.session.value.core.capture
                    .capture(SharePayload(text = site.url("/article/a")))
                TestListenableWorkerBuilder<DetailsLookupWorker>(TestApp.app).build().doWork()
            }
            assertEquals("Why Slow Mornings Matter", LibraryRows.items(TestApp.app).single().title)
            val paths = site.requests.map { it.url.encodedPath }
            assertTrue(paths.toString(), paths.all { it.startsWith("/article") || it == "/picture.jpg" })
            assertTrue(site.requests.all { it.headers["Cookie"] == null && it.headers["Referer"] == null })
            assertFalse("the diagnostics SDK was asked to start", TestApp.app.diagnostics.wasStartRequested)
        } finally {
            site.close()
        }
    }

    /**
     * Feature 005 T094 (FR-070, SC-008, contracts/feed-fetch.md): with every setting off, a Library
     * with a show checked moments ago asks nothing; opening the show asks its own feed once, a
     * conditional F1 with no cookies or referrer, and nothing else: no episode file, picture or page
     * loads until the person plays or opens something, and the diagnostics SDK never starts.
     */
    @Test
    fun aShowAsksOnlyItsOwnFeedAndOnlyWhenDue() {
        val feeds = FakeFeedServer()
        feeds.start()
        try {
            runBlocking {
                TestApp.app.session.value.core.settings.run {
                    setCrashReports(false, null)
                    setUsageDiagnostics(false, null)
                }
                TestApp.app.restartCore().await()
            }
            TestApp.app.session.value.core.testFeedAddresses =
                TestFeedAddresses { it.startsWith("http://127.0.0.1:") }
            // An add is fetched by the shell's check loops: the Library is on screen first.
            scenario = ActivityScenario.launch(MainActivity::class.java)
            compose.waitUntil(TIMEOUT_MS) {
                compose.onAllNodes(hasTestTag("add_show")).fetchSemanticsNodes().isNotEmpty()
            }
            val showId =
                runBlocking {
                    val added =
                        TestApp.app.session.value.core.shows
                            .add(feeds.url("/podcast.xml"))
                    (added as AddResult.Added).itemId
                }
            compose.waitUntil(TIMEOUT_MS) {
                compose.onAllNodes(hasTestTag("feed_item_$showId")).fetchSemanticsNodes().isNotEmpty()
            }
            Thread.sleep(SETTLE_MS)
            assertEquals("the Library asked again before a check was due", 1, feeds.requests.size)

            compose.onNodeWithTag("feed_item_$showId").performClick()
            compose.waitUntil(TIMEOUT_MS) { feeds.requests.size >= 2 }
            Thread.sleep(SETTLE_MS)
            assertEquals("only the feed, once per opening (F1)", listOf("/podcast.xml", "/podcast.xml"), feeds.paths())
            val check = feeds.requests.last()
            assertTrue("conditional (R7)", check.headers["If-None-Match"] != null)
            assertTrue(feeds.requests.all { it.headers["Cookie"] == null && it.headers["Referer"] == null })
            assertFalse("the diagnostics SDK was asked to start", TestApp.app.diagnostics.wasStartRequested)
        } finally {
            TestApp.app.session.value.core.testFeedAddresses = null
            feeds.close()
        }
    }

    /**
     * Feature 007 (Constitution III 2.5.0 and 2.6.0, review M3): with every setting off, "Find album
     * covers online" included, adding a music folder of the fixture files (T003) and the scan's
     * cover step send nothing. SAF can't be driven from tests and T032's folder hook isn't built
     * (research R12), so the files are read with the app's own TagReader and handed to the core the
     * way MusicScanRunner does; the runner's own rescan then runs its after-scan cover step.
     */
    @Test
    fun aMusicFolderWithEverythingOffSendsNothing() {
        runBlocking {
            TestApp.app.session.value.core.settings.run {
                setCrashReports(false, null)
                setUsageDiagnostics(false, null)
                setMusicCoversOnline(false)
            }
            TestApp.app.restartCore().await()
        }
        val session = TestApp.app.session.value
        val scans = session.musicScans ?: return
        val uid = Process.myUid()
        val before = TrafficStats.getUidTxBytes(uid)
        runBlocking { MusicFixtures.scan(session.core) }
        scans.rescan(ScanReason.OPENED)
        // The lookup waits 1.5 s before its first request: give it time to try.
        Thread.sleep(SETTLE_MS * 2)
        val albums =
            runBlocking {
                session.core.libraryFeed
                    .firstPage(limit = 50)
                    .items
                    .count { it.kind == ItemKind.Album }
            }
        assertTrue("the fixture albums are in the Library", albums >= 3)
        assertFalse("the diagnostics SDK was asked to start", TestApp.app.diagnostics.wasStartRequested)
        assertEquals("bytes sent by the app", 0L, TrafficStats.getUidTxBytes(uid) - before)
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
        const val SETTLE_MS = 3_000L
        const val SWIPES = 6
    }
}
