package app.metime.android.share

import android.content.Intent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.metime.android.R
import app.metime.android.shell.TestApp
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * T032, Constitution V end-to-end test: sharing to MeTime saves the item, confirms within a second
 * and returns; online, the item gets its title and a kept picture without the Library being opened
 * (FR-001–FR-010, SC-001, SC-004).
 */
@RunWith(AndroidJUnit4::class)
class ShareActivityTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val site = ShareTestServer()

    @Before
    fun setUp() {
        TestApp.freshInstall()
        site.start()
    }

    @After
    fun tearDown() {
        site.close()
        TestApp.freshInstall()
    }

    private fun share(
        text: String?,
        subject: String? = null,
        extras: Intent.() -> Unit = {},
    ): ActivityScenario<ShareActivity> {
        val intent =
            Intent(TestApp.app, ShareActivity::class.java).setAction(Intent.ACTION_SEND).setType("text/plain").apply {
                text?.let { putExtra(Intent.EXTRA_TEXT, it) }
                subject?.let { putExtra(Intent.EXTRA_SUBJECT, it) }
                extras()
            }
        return ActivityScenario.launch(intent)
    }

    private fun items() = LibraryRows.items(TestApp.app)

    private fun awaitFinished(
        scenario: ActivityScenario<ShareActivity>,
        withinMillis: Long,
    ) {
        val deadline = System.currentTimeMillis() + withinMillis
        while (scenario.state != Lifecycle.State.DESTROYED && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertEquals("the share closes by itself", Lifecycle.State.DESTROYED, scenario.state)
    }

    @Test
    fun aSharedLinkIsSavedAndTheShareClosesWithinASecond() {
        // Measured from when the activity is running; the emulator's own launch time isn't MeTime's.
        val scenario = share("Watch this: https://example.com/articles/a?utm_source=x", subject = "A title")
        awaitFinished(scenario, withinMillis = saved(1_000))
        val item = items().single()
        assertEquals("https://example.com/articles/a", item.url)
        assertEquals("A title", item.title)
        assertEquals("Watch this:", item.sharedText)
    }

    @Test
    fun onlineTheItemGetsItsTitleAndAKeptPictureWithoutOpeningTheLibrary() {
        awaitFinished(share(site.url("/article/mornings")), withinMillis = saved(1_000))
        val deadline = System.currentTimeMillis() + 10_000
        var item = items().single()
        val picture = File(TestApp.app.filesDir, "metime/pictures/${item.id}.jpg")
        while ((item.title != "Why Slow Mornings Matter" || !picture.exists()) &&
            System.currentTimeMillis() < deadline
        ) {
            Thread.sleep(200)
            item = items().single()
        }
        assertEquals("Why Slow Mornings Matter", item.title)
        assertTrue("the picture is kept with the item", picture.exists())
        assertTrue(
            "no cookies or referrer were sent",
            site.requests.none {
                it.headers["Cookie"] != null ||
                    it.headers["Referer"] != null
            },
        )
        assertTrue(site.requests.all { it.headers["User-Agent"]!!.startsWith("MeTime/") })
    }

    @Test
    fun aShareWithoutALinkSavesNothingAndSaysWhy() {
        val scenario = share("just some words")
        compose.onNodeWithText(TestApp.app.getString(R.string.share_no_link)).assertExists()
        assertTrue(items().isEmpty())
        scenario.close()
    }

    /** FR-006a: the problem card closes by itself. */
    @Test
    fun theProblemCardClosesByItself() {
        val scenario = share("just some words")
        compose.onNodeWithText(TestApp.app.getString(R.string.share_no_link)).assertExists()
        awaitFinished(scenario, withinMillis = PROBLEM_TIMEOUT_MILLIS)
    }

    /** Batch 3 review M4: turning the phone while the card shows doesn't leave an invisible window. */
    @Test
    fun aRecreatedShareStillClosesByItself() {
        val scenario = share("just some words")
        compose.onNodeWithText(TestApp.app.getString(R.string.share_no_link)).assertExists()
        scenario.recreate()
        awaitFinished(scenario, withinMillis = PROBLEM_TIMEOUT_MILLIS)
        assertTrue(items().isEmpty())
    }

    /** T080 (FR-027a): the app Android reports is saved as the sharing app. */
    @Test
    fun theReportedSharingAppIsSaved() {
        awaitFinished(
            share("https://example.com/from-youtube") {
                putExtra("androidx.core.app.EXTRA_CALLING_PACKAGE", "com.google.android.youtube")
            },
            withinMillis = saved(1_000),
        )
        awaitFinished(
            share("https://example.com/from-chrome") {
                putExtra(Intent.EXTRA_REFERRER, android.net.Uri.parse("android-app://com.android.chrome"))
            },
            withinMillis = saved(1_000),
        )
        val byUrl = items().associateBy { it.url }
        assertEquals("youtube", byUrl["https://example.com/from-youtube"]?.sharedFromApp)
        assertEquals("reported", byUrl["https://example.com/from-youtube"]?.sharedFromBasis)
        assertEquals("chrome", byUrl["https://example.com/from-chrome"]?.sharedFromApp)
    }

    @Test
    fun aLinkThatIsntAWebAddressIsRefused() {
        val scenario = share("ftp://files.example.com/a.zip")
        compose.onNodeWithText(TestApp.app.getString(R.string.share_unsupported_link)).assertExists()
        assertTrue(items().isEmpty())
        scenario.close()
    }

    @Test
    fun theSameLinkSharedTwiceIsOneItem() {
        awaitFinished(share("https://youtu.be/dQw4w9WgXcQ"), withinMillis = saved(1_000))
        awaitFinished(share("https://www.youtube.com/watch?v=dQw4w9WgXcQ&si=abc"), withinMillis = saved(1_000))
        assertEquals(1, items().size)
    }

    @Test
    fun aShareOnFirstLaunchAlsoSetsUpTheApp() {
        // freshInstall() left no library: the share's session creates it.
        awaitFinished(share("https://example.com/first"), withinMillis = saved(2_000))
        assertEquals(listOf("https://example.com/first"), items().map { it.url })
    }

    /** Feature 006 (T046): "Saved to Me Time" with Add to playlist, and the item lands in the playlist. */
    @Test
    fun theSavedCardAddsTheItemToAPlaylist() {
        if (!TestApp.app.session.value.core.supportsPlaylists) return
        val playlistId =
            runBlocking {
                TestApp.app.session.value
                    .awaitStarted()
                (
                    TestApp.app.session.value.core.playlists
                        .create("Later") as app.metime.core.playlists.PlaylistCreateResult.Created
                ).playlistId
            }
        val scenario = share(site.url("/article/mornings"))
        compose.waitUntil(
            5_000,
        ) { compose.onAllNodesWithTag("share_add_to_playlist").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("share_add_to_playlist").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Later").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Later").performClick()
        awaitFinished(scenario, withinMillis = 5_000)
        val entries =
            runBlocking {
                TestApp.app.session.value.core.playlists
                    .entries(playlistId, null, 10)
                    .entries
            }
        assertEquals(
            listOf(items().single().id),
            entries.map {
                (it.target as app.metime.core.playlists.EntryTarget.Item).item.id
            },
        )
    }

    private companion object {
        /**
         * Where playlists are on, "Saved" stays 4 s with Add to playlist (feature 006, R8), and
         * longer if accessibility settings ask.
         */
        fun saved(millis: Long): Long =
            if (TestApp.app.session.value.core.supportsPlaylists) millis + SAVED_CARD_MILLIS else millis

        const val SAVED_CARD_MILLIS = 8_000L

        /** The problem card's 6 s, with room for accessibility settings that lengthen it. */
        const val PROBLEM_TIMEOUT_MILLIS = 15_000L
    }
}
