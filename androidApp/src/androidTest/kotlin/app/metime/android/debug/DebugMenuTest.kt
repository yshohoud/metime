package app.metime.android.debug

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.metime.android.MainActivity
import app.metime.android.shell.TestApp
import app.metime.core.StartupState
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.text.NumberFormat

/** The debug menu's library actions report what they did (debug builds only). */
@RunWith(AndroidJUnit4::class)
class DebugMenuTest {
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
    fun loadingTheSampleLibraryConfirmsTheCounts() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntil(
            TIMEOUT_MS,
        ) { compose.onAllNodes(hasTestTag("nav_settings")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("nav_settings").performClick()
        compose.onNode(hasScrollAction()).performScrollToNode(hasTestTag("debug_menu_entry"))
        compose.onNodeWithTag("debug_menu_entry").performClick()
        compose.onNodeWithText("Load sample library (10,000 items)").performScrollTo().performClick()

        compose.waitUntil(
            TIMEOUT_MS,
        ) { compose.onAllNodes(hasTestTag("debug_result")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Sample library loaded").assertIsDisplayed()
        // Formatted the same way the app formats it, so the test passes in any device locale.
        val tenThousand = NumberFormat.getIntegerInstance().format(10_000)
        compose.onNode(hasText("$tenThousand items", substring = true)).assertIsDisplayed()
        compose.onNode(hasText("300 playlists", substring = true)).assertIsDisplayed()
        // The sample has notes on every 11th item (shared SampleLibrary).
        compose.onNode(hasText("910 notes", substring = true)).assertIsDisplayed()
    }

    private companion object {
        const val TIMEOUT_MS = 30_000L
    }

    /** T130: a blocking simulation lasts one session, so it can't trap you. */
    @Test
    fun blockingSimulationsLastOneSession() {
        TestApp.simulateStartup(SimulatedStartup.REPAIRING)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntil(
            TIMEOUT_MS,
        ) { compose.onAllNodes(hasTestTag("screen_repairing")).fetchSemanticsNodes().isNotEmpty() }
        scenario?.close()
        runBlocking { TestApp.app.restartCore().await() }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntil(
            TIMEOUT_MS,
        ) { compose.onAllNodes(hasTestTag("empty_library")).fetchSemanticsNodes().isNotEmpty() }
    }

    /** T130: the failing-migration switch never stamps a library as a newer version. */
    @Test
    fun failingMigrationSwitchNeverStampsANewerVersion() {
        DebugSettings.setSimulateMigrationFailure(TestApp.app, true)
        runBlocking {
            TestApp.app.restartCore().await()
            TestApp.app.session.value
                .awaitStarted()
            TestApp.app.restartCore().await()
            TestApp.app.session.value
                .awaitStarted()
        }
        val state = TestApp.app.session.value.startup.value
        assertTrue("expected an open library after the one-shot switch, got $state", state is StartupState.Ready)
    }
}
