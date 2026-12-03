package app.metime.android.open

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.matcher.IntentMatchers.hasAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import app.metime.android.BuildVariantHooks
import app.metime.android.MainActivity
import app.metime.android.shell.TestApp
import app.metime.core.library.model.ItemKind
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * T050 (FR-022–FR-026, research R11): the YouTube viewer with a fake player page. The notice shows
 * once; playback starts on screen; MeTime's controls never cover the player, which is at least
 * 200 × 200 dp; links go to the YouTube app or a browser; leaving the app pauses and saves; a
 * subframe can't speak for the page; closing records time on screen.
 */
@RunWith(AndroidJUnit4::class)
class YouTubeViewerTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null
    private lateinit var id: String

    @Before
    fun setUp() {
        TestApp.freshInstall()
        id = OpenTestItems.add("https://www.youtube.com/watch?v=dQw4w9WgXcQ", "youtube", ItemKind.Video, "A video")
        Intents.init()
        Intents
            .intending(
                hasAction(Intent.ACTION_VIEW),
            ).respondWith(Instrumentation.ActivityResult(Activity.RESULT_OK, null))
    }

    @After
    fun tearDown() {
        Intents.release()
        BuildVariantHooks.testEmbedPage = null
        BuildVariantHooks.fakeInstalledPackages = null
        scenario?.close()
        TestApp.freshInstall()
    }

    /** Whether [tag] is on screen; false while one activity hands over to the other (no screen yet). */
    private fun shown(tag: String) =
        runCatching { compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }.getOrDefault(false)

    private fun openVideo() {
        scenario = scenario ?: ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntil(TIMEOUT_MS) { shown("feed_item_$id") }
        compose.onNodeWithTag("feed_item_$id").performClick()
        compose.waitUntil(TIMEOUT_MS) { shown("viewer_close") }
    }

    private fun close() {
        compose.onNodeWithTag("viewer_close").performClick()
        compose.waitUntil(TIMEOUT_MS) { shown("feed_item_$id") }
    }

    @Test
    fun theNoticeShowsOnceThenTheVideoPlaysAndItsPlaceIsKept() {
        BuildVariantHooks.testEmbedPage = FakePlayer.page()
        openVideo()
        compose.onNodeWithTag("viewer_notice").assertIsDisplayed()
        assertFalse("nothing plays before the notice is accepted", shown("viewer_player"))
        compose.onNodeWithTag("notice_continue").performClick()
        compose.waitUntil(TIMEOUT_MS) { shown("viewer_player") }
        Thread.sleep(PLAY_MS)
        close()
        compose.waitUntil(TIMEOUT_MS) { "time_spent" in OpenTestItems.events(id) }
        assertTrue("its place is saved on close", OpenTestItems.progress(id) > 0)
        assertEquals("in_progress", OpenTestItems.state(id))

        openVideo()
        assertFalse("said once", shown("viewer_notice"))
        compose.onNodeWithTag("viewer_player").assertIsDisplayed()
        close()
    }

    @Test
    fun theControlsNeverCoverThePlayerWhichIsAtLeast200dp() {
        BuildVariantHooks.testEmbedPage = FakePlayer.page()
        acceptNotice()
        openVideo()
        val player = compose.onNodeWithTag("viewer_player").fetchSemanticsNode().boundsInRoot
        for (tag in listOf("viewer_close", "viewer_controls")) {
            val other = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
            assertFalse("$tag overlaps the player", player.overlaps(other))
        }
        val density =
            InstrumentationRegistry
                .getInstrumentation()
                .targetContext.resources.displayMetrics.density
        assertTrue("width", player.width / density >= 200.dp.value)
        assertTrue("height", player.height / density >= MIN_HEIGHT_DP)
        close()
    }

    @Test
    fun aLinkFromThePlayerGoesToTheYouTubeAppOrABrowserNeverTheViewer() {
        val link = "https://www.youtube.com/watch?v=other"
        BuildVariantHooks.testEmbedPage = FakePlayer.page(leaveTo = link)
        BuildVariantHooks.fakeInstalledPackages = emptySet() // The emulator may have YouTube installed.
        acceptNotice()
        openVideo()
        compose.waitUntil(TIMEOUT_MS) { Intents.getIntents().any { it.dataString == link } }
        val toBrowser = Intents.getIntents().last { it.dataString == link }
        // makeMainSelectorActivity nests the browser category one selector down.
        val browser =
            generateSequence(
                toBrowser.selector,
            ) { it.selector }.any { it.hasCategory(Intent.CATEGORY_APP_BROWSER) }
        assertTrue("a browser when the app isn't installed: $toBrowser", browser)
        compose.onNodeWithTag("viewer_player").assertIsDisplayed() // Still in the viewer, not navigated away.
        close()

        BuildVariantHooks.fakeInstalledPackages = setOf("com.google.android.youtube")
        val before = Intents.getIntents().size
        openVideo()
        compose.waitUntil(TIMEOUT_MS) { Intents.getIntents().drop(before).any { it.dataString == link } }
        assertEquals(
            "com.google.android.youtube",
            Intents
                .getIntents()
                .drop(before)
                .last { it.dataString == link }
                .`package`,
        )
        close()
    }

    @Test
    fun leavingTheAppPausesAndSavesThePlace() {
        BuildVariantHooks.testEmbedPage = FakePlayer.page()
        acceptNotice()
        openVideo()
        Thread.sleep(SHORT_PLAY_MS)
        // Home: MeTime goes to the background.
        InstrumentationRegistry.getInstrumentation().targetContext.startActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        // The pause is saved at once, well before the 10-second save (FR-022, FR-024).
        compose.waitUntil(PAUSE_SAVED_MS) { OpenTestItems.progress(id) > 0 }
        // Close the viewer left in the background, so the next test starts clean.
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            ActivityLifecycleMonitorRegistry
                .getInstance()
                .getActivitiesInStage(Stage.STOPPED)
                .filterIsInstance<EmbedViewerActivity>()
                .forEach { it.finish() }
        }
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
    }

    @Test
    fun aSubframeCantSpeakForThePage() {
        BuildVariantHooks.testEmbedPage = FakePlayer.page(subframeSaysEnded = true)
        acceptNotice()
        openVideo()
        Thread.sleep(PLAY_MS)
        close()
        assertFalse("finished" in OpenTestItems.events(id))
        assertTrue(OpenTestItems.state(id) != "finished")
    }

    private fun acceptNotice() =
        kotlinx.coroutines.runBlocking {
            TestApp.app.session.value.core.settings
                .acceptYouTubeNotice(
                    kotlin.time.Clock.System
                        .now(),
                )
        }

    private fun androidx.compose.ui.geometry.Rect.overlaps(other: androidx.compose.ui.geometry.Rect) =
        left < other.right && other.left < right && top < other.bottom && other.top < bottom

    private companion object {
        const val TIMEOUT_MS = 10_000L
        const val SHORT_PLAY_MS = 1_500L
        const val PAUSE_SAVED_MS = 5_000L
        const val VIEWPORT_SHARE = 0.75f + 0.15f // The player is at most 3/4 tall, below the close button.
        const val PLAY_MS = 3_000L // Over the 2 s minimum for time spent (FR-004).
        const val MIN_HEIGHT_DP = 200f
    }
}
