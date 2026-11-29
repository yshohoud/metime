package app.metime.android.shell

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.metime.android.MainActivity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** T036: first launch, one-tap navigation and last-area restore (User Story 1). */
@RunWith(AndroidJUnit4::class)
class ShellNavigationTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null

    private val areas = listOf("library", "playlists", "insights", "settings")

    @Before
    fun setUp() = TestApp.freshInstall()

    @After
    fun tearDown() {
        scenario?.close()
        TestApp.freshInstall()
    }

    private fun launch() {
        scenario?.close()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntil(STARTUP_TIMEOUT_MS) { compose.onAllNodes(hasAnyAreaTag()).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun hasAnyAreaTag() =
        areas
            .map {
                androidx.compose.ui.test
                    .hasTestTag("empty_$it")
            }.reduce { a, b -> a or b }

    private fun relaunch() {
        scenario?.close()
        scenario = null
        launch()
    }

    @Test
    fun firstLaunchShowsLibraryWithNoDialog() {
        launch()
        compose.onNodeWithTag("empty_library").assertIsDisplayed()
        compose.onAllNodes(isDialog()).fetchSemanticsNodes().let { check(it.isEmpty()) { "unexpected dialog" } }
    }

    @Test
    fun everyAreaOpensInOneTapFromAnyOther() {
        launch()
        for (from in areas) {
            compose.onNodeWithTag("nav_$from").performClick()
            compose.onNodeWithTag("empty_$from").assertIsDisplayed()
            for (to in areas - from) {
                compose.onNodeWithTag("nav_$to").performClick()
                compose.onNodeWithTag("empty_$to").assertIsDisplayed()
                compose.onNodeWithTag("nav_$from").performClick()
            }
        }
    }

    @Test
    fun restartRestoresLastArea() {
        launch()
        compose.onNodeWithTag("nav_playlists").performClick()
        scenario?.close()
        scenario = null
        TestApp.awaitBackgroundWrites()
        // A new core too, so the test proves the area was saved, not just kept in memory.
        runBlocking { TestApp.app.restartCore().await() }
        relaunch()
        compose.onNodeWithTag("empty_playlists").assertIsDisplayed()
    }

    @Test
    fun leavingForMoreThanADayOpensLibrary() {
        launch()
        compose.onNodeWithTag("nav_insights").performClick()
        scenario?.close()
        scenario = null
        TestApp.awaitBackgroundWrites()
        TestApp.moveClockForward(hours = 25)
        launch()
        compose.onNodeWithTag("empty_library").assertIsDisplayed()
    }

    /** T124: after the 24-hour fallback, leaving again brings back the Library, not the old area. */
    @Test
    fun theLibraryShownAfterTheFallbackIsWhatComesBack() {
        launch()
        compose.onNodeWithTag("nav_insights").performClick()
        scenario?.close()
        scenario = null
        TestApp.awaitBackgroundWrites()
        TestApp.moveClockForward(hours = 25)
        launch()
        compose.onNodeWithTag("empty_library").assertIsDisplayed()
        scenario?.close()
        scenario = null
        TestApp.awaitBackgroundWrites()
        launch()
        compose.onNodeWithTag("empty_library").assertIsDisplayed()
    }

    /** T124: a still-running app that comes back after a day opens the Library. */
    @Test
    fun returningToARunningAppAfterADayOpensLibrary() {
        launch()
        compose.onNodeWithTag("nav_playlists").performClick()
        scenario?.moveToState(Lifecycle.State.CREATED)
        TestApp.awaitBackgroundWrites()
        TestApp.moveClockForward(hours = 25)
        scenario?.moveToState(Lifecycle.State.RESUMED)
        compose.waitUntil(STARTUP_TIMEOUT_MS) {
            compose.onAllNodes(hasTestTag("empty_library")).fetchSemanticsNodes().isNotEmpty()
        }
    }

    /** T135: leaving is recorded even when the activity is destroyed before the app counts as stopped. */
    @Test
    fun leavingIsRecordedEvenWhenTheActivityIsDestroyed() {
        launch()
        compose.onNodeWithTag("nav_playlists").performClick()
        TestApp.moveClockForward(hours = 23)
        scenario?.close()
        scenario = null
        TestApp.awaitBackgroundWrites()
        TestApp.moveClockForward(hours = 25)
        launch()
        compose.onNodeWithTag("empty_playlists").assertIsDisplayed()
    }

    private companion object {
        const val STARTUP_TIMEOUT_MS = 10_000L
    }
}
