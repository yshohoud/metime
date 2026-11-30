package app.metime.android.library

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.metime.android.MainActivity
import app.metime.android.debug.DebugSettings
import app.metime.android.library.SampleItemsInLibrary.id
import app.metime.android.shell.TestApp
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * T030: read errors are shown, never a blank screen, and Try again recovers (R11, Constitution XI).
 * Position after switching areas and live updates are in LibraryScreenTest.
 */
@RunWith(AndroidJUnit4::class)
class LibraryPositionTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun setUp() {
        TestApp.freshInstall()
        TestApp.sampleLibrary()
    }

    @After
    fun tearDown() {
        scenario?.close()
        TestApp.freshInstall()
    }

    private fun open() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    private fun waitFor(tag: String) =
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun aFailedFirstPageShowsAnErrorScreenAndTryAgainRecovers() {
        DebugSettings.setSimulatedFeedError(TestApp.app, DebugSettings.FEED_ERROR_FIRST)
        TestApp.restart()
        open()
        waitFor("screen_feed_error")
        compose.onNodeWithTag("button_feed_retry").performClick()
        waitFor("feed_item_${id(0)}")
        compose.onNodeWithTag("feed_item_${id(0)}").assertIsDisplayed()
    }

    @Test
    fun aFailedLaterPageKeepsTheItemsAndShowsABanner() {
        DebugSettings.setSimulatedFeedError(TestApp.app, DebugSettings.FEED_ERROR_LATER)
        TestApp.restart()
        open()
        waitFor("feed_item_${id(0)}")
        val feed = compose.onNodeWithTag("library_feed")
        compose.waitUntil(TIMEOUT_MS) {
            feed.performTouchInput { swipeUp() }
            compose.onAllNodes(hasTestTag("banner_feed_error")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("button_feed_retry").performClick()
        compose.waitUntil(
            TIMEOUT_MS,
        ) { compose.onAllNodes(hasTestTag("banner_feed_error")).fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithTag("library_feed").assertIsDisplayed()
    }

    private companion object {
        const val TIMEOUT_MS = 15_000L
    }
}
