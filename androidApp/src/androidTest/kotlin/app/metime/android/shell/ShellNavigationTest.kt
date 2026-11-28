package app.metime.android.shell

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.metime.android.MainActivity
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
        relaunch()
        compose.onNodeWithTag("empty_playlists").assertIsDisplayed()
    }

    @Test
    fun leavingForMoreThanADayOpensLibrary() {
        launch()
        compose.onNodeWithTag("nav_insights").performClick()
        scenario?.close()
        scenario = null
        TestApp.moveClockForward(hours = 25)
        launch()
        compose.onNodeWithTag("empty_library").assertIsDisplayed()
    }

    private companion object {
        const val STARTUP_TIMEOUT_MS = 10_000L
    }
}
