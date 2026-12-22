package app.metime.android.settings

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.metime.android.BuildConfig
import app.metime.android.MainActivity
import app.metime.android.shell.TestApp
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** T073: Settings sections, opt-in privacy with a disclosure, persistence, storage and About (US3). */
@RunWith(AndroidJUnit4::class)
class SettingsTest {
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

    private fun openSettings() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntil(
            TIMEOUT_MS,
        ) { compose.onAllNodes(hasTestTag("nav_settings")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("nav_settings").performClick()
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasScrollAction()).fetchSemanticsNodes().isNotEmpty() }
        // Privacy is the last section.
        scrollTo("text_privacy_explanation")
    }

    private fun scrollTo(tag: String) {
        compose.onNode(hasScrollAction()).performScrollToNode(hasTestTag(tag))
    }

    /**
     * Presses a switch the way TalkBack does, through its own click action. Scrolling to it leaves it at
     * the top of the list, under the large top app bar on a small screen (CI's 320x640 emulator), where
     * a simulated touch would land on the bar instead.
     */
    private fun click(tag: String) {
        scrollTo(tag)
        compose.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick)
    }

    private val settings get() = TestApp.app.session.value.core.settings.current.value

    /** Constitution III v2.0: both on by default, explained in the section, which comes last. */
    @Test
    fun privacyOptionsAreOnByDefaultAndExplained() {
        openSettings()
        compose.onNodeWithTag("switch_crash_reports").assertIsOn()
        compose.onNodeWithTag("switch_usage_diagnostics").assertIsOn()
        compose.onNodeWithTag("text_privacy_explanation").assertIsDisplayed()
        compose.onNode(hasText("Sentry", substring = true)).assertIsDisplayed()
    }

    @Test
    fun turningOffIsImmediateAndNeedsNoConfirmation() {
        openSettings()
        click("switch_crash_reports")
        assertEquals(0, compose.onAllNodes(hasTestTag("dialog_disclosure")).fetchSemanticsNodes().size)
        compose.waitUntil(TIMEOUT_MS) { !settings.crashReports.enabled }
        compose.onNodeWithTag("switch_crash_reports").assertIsOff()
    }

    @Test
    fun turningBackOnNeedsTheDisclosureAndCancelLeavesItOff() {
        openSettings()
        click("switch_crash_reports")
        compose.waitUntil(TIMEOUT_MS) { !settings.crashReports.enabled }
        click("switch_crash_reports")
        compose.onNodeWithTag("dialog_disclosure").assertIsDisplayed()
        compose.onNodeWithTag("button_disclosure_cancel").performClick()
        compose.onNodeWithTag("switch_crash_reports").assertIsOff()
    }

    @Test
    fun choicesSurviveARestart() {
        openSettings()
        click("switch_usage_diagnostics")
        compose.waitUntil(TIMEOUT_MS) { !settings.usageDiagnostics.enabled }
        click("switch_usage_diagnostics")
        compose.onNodeWithTag("button_disclosure_confirm").performClick()
        compose.waitUntil(TIMEOUT_MS) { settings.usageDiagnostics.enabled }
        assertTrue("the confirmation time is stored", settings.usageDiagnostics.consentedAt != null)
        click("switch_crash_reports")
        compose.waitUntil(TIMEOUT_MS) { !settings.crashReports.enabled }

        scenario?.close()
        runBlocking { TestApp.app.restartCore().await() }
        openSettings()
        compose.onNodeWithTag("switch_usage_diagnostics").assertIsOn()
        compose.onNodeWithTag("switch_crash_reports").assertIsOff()
    }

    @Test
    fun storageShowsATotal() {
        openSettings()
        scrollTo("row_storage")
        compose.waitUntil(TIMEOUT_MS) {
            compose
                .onAllNodes(
                    hasTestTag("row_storage") and hasText("B", substring = true),
                ).fetchSemanticsNodes()
                .isNotEmpty()
        }
    }

    @Test
    fun aboutShowsVersionPolicyLicensesAndSupport() {
        openSettings()
        scrollTo("row_version")
        compose.onNodeWithText("${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})").assertIsDisplayed()
        for (tag in listOf("row_privacy_policy", "row_licenses", "row_support")) {
            scrollTo(tag)
            compose.onNodeWithTag(tag).assertIsDisplayed()
        }
        // The row's click action, not a screen tap: on small screens a row scrolled to the edge can
        // sit under the top or bottom bar, which would take the tap.
        scrollTo("row_licenses")
        compose.onNodeWithTag("row_licenses").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(
            TIMEOUT_MS,
        ) { compose.onAllNodes(hasTestTag("screen_licenses")).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun noEntriesForUnreleasedFeatures() {
        openSettings()
        for (word in listOf("Playback", "Downloads", "Folders", "Account", "Sync", "coming soon")) {
            assertEquals(
                "no \"$word\" entry",
                0,
                compose.onAllNodes(hasText(word, substring = true, ignoreCase = true)).fetchSemanticsNodes().size,
            )
        }
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
    }
}
