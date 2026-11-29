package app.metime.android.shell

import android.content.pm.ActivityInfo
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.metime.android.MainActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/** T056: navigation bar at compact width, rail at medium, drawer at expanded, in both orientations. */
@RunWith(AndroidJUnit4::class)
class AdaptiveLayoutTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun setUp() = TestApp.freshInstall()

    @After
    fun tearDown() {
        scenario?.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
        scenario?.close()
        TestApp.freshInstall()
    }

    @Test
    fun layoutForEveryWindowSize() {
        // Phones: portrait and landscape.
        assertEquals(NavigationSuiteType.NavigationBar, navigationTypeFor(411, 891))
        assertEquals(NavigationSuiteType.NavigationRail, navigationTypeFor(891, 411))
        // Small tablets and foldables, both orientations.
        assertEquals(NavigationSuiteType.NavigationRail, navigationTypeFor(673, 841))
        assertEquals(NavigationSuiteType.NavigationRail, navigationTypeFor(841, 673))
        // Large tablets: upright is medium width, on its side expanded.
        assertEquals(NavigationSuiteType.NavigationRail, navigationTypeFor(800, 1280))
        assertEquals(NavigationSuiteType.NavigationDrawer, navigationTypeFor(1280, 800))
        // A very wide but short window still gets a rail, not a drawer.
        assertEquals(NavigationSuiteType.NavigationRail, navigationTypeFor(1300, 400))
    }

    /** Bar: the items sit side by side. Rail or drawer: they're stacked. */
    private fun itemsAreSideBySide(): Boolean {
        val a = compose.onNodeWithTag("nav_library").fetchSemanticsNode().boundsInRoot
        val b = compose.onNodeWithTag("nav_playlists").fetchSemanticsNode().boundsInRoot
        return abs(a.top - b.top) < 1f && abs(a.left - b.left) > 1f
    }

    private fun launch() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodes(hasTestTag("empty_library")).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun phoneShowsABarUprightAndARailOnItsSide() {
        launch()
        scenario?.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
        compose.waitForIdle()
        compose.waitUntil(TIMEOUT_MS) { itemsAreSideBySide() }

        scenario?.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodes(hasTestTag("nav_library")).fetchSemanticsNodes().isNotEmpty() && !itemsAreSideBySide()
        }
    }
}

private const val TIMEOUT_MS = 10_000L
