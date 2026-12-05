package app.metime.android.shell

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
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

    /**
     * Waits for the previous test's activity to be reported stopped first: that report comes about
     * 700 ms late, and arriving after this test's simulated failure it would record that failure as
     * the one the user left, so launching would retry it (T136) and skip the message (CI flake).
     */
    @Before
    fun setUp() {
        TestApp.awaitProcessStopped()
        TestApp.freshInstall()
    }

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
        // T133: content lost in unknown numbers is named.
        compose.onNodeWithText("Some of your notes couldn't be recovered.", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("dialog_recovered_ok").performClick()
        compose.onNodeWithTag("empty_library").assertIsDisplayed()
    }

    @Test
    fun unexpectedStartupFailureShowsCouldNotStart() {
        // A real failure: the debug build's database drivers throw when opening the library.
        launchWith(SimulatedStartup.COULDNT_START, "screen_unexpected_error")
        compose.onNodeWithText("Me Time couldn't start").assertIsDisplayed()
        compose.onNodeWithText("Your data hasn't been deleted", substring = true).assertIsDisplayed()
    }

    /** T136: "Try again" on the couldn't-start screen really starts again. */
    @Test
    fun tryAgainAfterCouldNotStartOpensTheLibrary() {
        launchWith(SimulatedStartup.COULDNT_START, "screen_unexpected_error")
        compose.onNodeWithTag("button_try_again").performClick()
        compose.waitUntil(
            TIMEOUT_MS,
        ) { compose.onAllNodes(hasTestTag("empty_library")).fetchSemanticsNodes().isNotEmpty() }
    }

    /** T136: coming back to the app after a failed start tries again by itself. */
    @Test
    fun returningToTheAppAfterAFailedStartTriesAgain() {
        launchWith(SimulatedStartup.COULDNT_START, "screen_unexpected_error")
        scenario?.moveToState(Lifecycle.State.CREATED)
        TestApp.awaitBackgroundWrites()
        scenario?.moveToState(Lifecycle.State.RESUMED)
        compose.waitUntil(
            TIMEOUT_MS,
        ) { compose.onAllNodes(hasTestTag("empty_library")).fetchSemanticsNodes().isNotEmpty() }
    }

    /** T132: not enough room to repair is explained, and Try again retries. */
    @Test
    fun notEnoughSpaceToRepairIsExplained() {
        launchWith(SimulatedStartup.NEEDS_SPACE, "screen_repair_needs_space")
        compose.onNodeWithText("Me Time needs more space").assertIsDisplayed()
        compose.onNodeWithText("Your library hasn't been changed", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("button_try_again").performClick()
        compose.waitUntil(
            TIMEOUT_MS,
        ) { compose.onAllNodes(hasTestTag("empty_library")).fetchSemanticsNodes().isNotEmpty() }
    }

    /** T127: at the largest font size the dialog's text scrolls rather than being cut off. */
    @Test
    fun recoveredMessageIsReadableAtTheLargestFontSize() {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        automation.executeShellCommand("settings put system font_scale 2.0").close()
        try {
            launchWith(SimulatedStartup.RECOVERED, "dialog_recovered")
            compose
                .onNodeWithText("7 couldn't be recovered", substring = true)
                .performScrollTo()
                .assertIsDisplayed()
        } finally {
            automation.executeShellCommand("settings put system font_scale 1.0").close()
        }
    }

    /** T129: a really damaged library goes through the real repair and the real message. */
    @Test
    fun aRealDamagedLibraryShowsTheRepairedMessage() {
        TestApp.damagedSampleLibrary("pages")
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntil(REPAIR_TIMEOUT_MS) {
            compose.onAllNodes(hasTestTag("dialog_recovered")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("We repaired your library").assertIsDisplayed()
        compose.onNodeWithText("Recovered:", substring = true).assertIsDisplayed()
    }

    /** T129: a library with a destroyed header really starts fresh. */
    @Test
    fun aRealDestroyedLibraryStartsFresh() {
        TestApp.damagedSampleLibrary("header")
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntil(REPAIR_TIMEOUT_MS) {
            compose.onAllNodes(hasTestTag("dialog_recovered")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("We started a fresh library").assertIsDisplayed()
    }

    @Test
    fun nothingRecoveredSaysLibraryStartedFresh() {
        launchWith(SimulatedStartup.RECOVERED_EMPTY, "dialog_recovered")
        compose.onNodeWithText("We started a fresh library").assertIsDisplayed()
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
        const val REPAIR_TIMEOUT_MS = 60_000L
    }
}
