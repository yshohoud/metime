package app.metime.android.shell

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.metime.android.MainActivity
import app.metime.android.debug.SimulatedStartup
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** T038: each startup state shows the right, honest message (FR-010, Constitution XI). */
@RunWith(AndroidJUnit4::class)
class StartupMessagesTest {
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

    private fun launchWith(
        state: String,
        waitForTag: String,
    ) {
        TestApp.simulateStartup(state)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasTestTag(waitForTag)).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun lowStorageBannerDoesNotBlock() {
        launchWith(SimulatedStartup.LOW_STORAGE, "banner_low_storage")
        compose.onNodeWithTag("banner_low_storage").assertIsDisplayed()
        // The rest of the app still works.
        compose.onNodeWithTag("nav_settings").performClick()
        compose.onNodeWithTag("empty_settings").assertIsDisplayed()
    }

    @Test
    fun migrationFailedExplainsDataIsSafe() {
        launchWith(SimulatedStartup.MIGRATION_FAILED, "screen_migration_failed")
        compose.onNodeWithText("Your library couldn't be updated").assertIsDisplayed()
        compose.onNodeWithText("Your saved items are safe", substring = true).assertIsDisplayed()
    }

    @Test
    fun repairProgressIsShownWhileRepairing() {
        launchWith(SimulatedStartup.REPAIRING, "screen_repairing")
        compose.onNodeWithText("Repairing your library…").assertIsDisplayed()
    }

    @Test
    fun recoveredMessageShowsCounts() {
        launchWith(SimulatedStartup.RECOVERED, "dialog_recovered")
        compose.onNodeWithText("We repaired your library").assertIsDisplayed()
        compose.onNodeWithText("120 items", substring = true).assertIsDisplayed()
        compose.onNodeWithText("3 playlists", substring = true).assertIsDisplayed()
        compose.onNodeWithText("45 notes", substring = true).assertIsDisplayed()
        compose.onNodeWithText("7 couldn't be recovered", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("dialog_recovered_ok").performClick()
        compose.onNodeWithTag("empty_library").assertIsDisplayed()
    }

    @Test
    fun unexpectedStartupFailureShowsCouldNotStart() {
        // A real failure: the debug build's database drivers throw when opening the library.
        launchWith(SimulatedStartup.COULDNT_START, "screen_unexpected_error")
        compose.onNodeWithText("MeTime couldn't start").assertIsDisplayed()
        compose.onNodeWithText("Your data hasn't been deleted", substring = true).assertIsDisplayed()
    }

    @Test
    fun nothingRecoveredSaysLibraryStartedFresh() {
        launchWith(SimulatedStartup.RECOVERED_EMPTY, "dialog_recovered")
        compose.onNodeWithText("We started a fresh library").assertIsDisplayed()
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
    }
}
