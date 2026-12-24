package app.metime.android.settings

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.matcher.IntentMatchers.hasAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.metime.android.MainActivity
import app.metime.android.shell.TestApp
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** T092: export shares a content:// file; erase takes two steps and leaves a first-launch state (US4). */
@RunWith(AndroidJUnit4::class)
class YourDataTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun setUp() {
        TestApp.freshInstall()
        Intents.init()
        // Answer the share sheet instead of showing it.
        Intents
            .intending(
                hasAction(Intent.ACTION_CHOOSER),
            ).respondWith(Instrumentation.ActivityResult(Activity.RESULT_OK, null))
    }

    @After
    fun tearDown() {
        Intents.release()
        scenario?.close()
        TestApp.freshInstall()
    }

    /**
     * Presses a row the way TalkBack does, through its own click action. Scrolling to it leaves it at
     * the top of the list, under the large top app bar on a small screen (CI's 320x640 emulator), where
     * a simulated touch would land on the bar instead.
     */
    private fun press(tag: String) {
        compose.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick)
    }

    private fun openSettingsAt(tag: String) {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntil(
            TIMEOUT_MS,
        ) { compose.onAllNodes(hasTestTag("nav_settings")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("nav_settings").performClick()
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasScrollAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasScrollAction()).performScrollToNode(hasTestTag(tag))
    }

    @Test
    fun exportOpensTheShareSheetWithAContentUri() {
        openSettingsAt("row_export")
        press("row_export")
        compose.waitUntil(TIMEOUT_MS) { Intents.getIntents().any { it.action == Intent.ACTION_CHOOSER } }

        val chooser = Intents.getIntents().first { it.action == Intent.ACTION_CHOOSER }

        @Suppress("DEPRECATION")
        val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!

        @Suppress("DEPRECATION")
        val uri = send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)!!
        assertEquals("content", uri.scheme)
        assertEquals("application/json", send.type)
        assertEquals(0, compose.onAllNodes(hasTestTag("dialog_export")).fetchSemanticsNodes().size)
    }

    /** T151: an export that finishes while MeTime is in the background is shared when the user returns. */
    @Test
    fun anExportFinishedInTheBackgroundIsSharedOnReturn() {
        TestApp.sampleLibrary()
        openSettingsAt("row_export")
        press("row_export")
        scenario!!.moveToState(Lifecycle.State.CREATED)
        val exports = java.io.File(TestApp.app.filesDir, "metime/cache/exports")
        compose.waitUntil(EXPORT_TIMEOUT_MS) { exports.listFiles().orEmpty().any { it.name.endsWith(".json") } }
        Thread.sleep(SETTLE_MS)
        assertEquals(
            "no share sheet while in the background",
            0,
            Intents.getIntents().count {
                it.action ==
                    Intent.ACTION_CHOOSER
            },
        )
        scenario!!.moveToState(Lifecycle.State.RESUMED)
        compose.waitUntil(TIMEOUT_MS) { Intents.getIntents().any { it.action == Intent.ACTION_CHOOSER } }
    }

    @Test
    fun eraseTakesTwoStepsAndLeavesAFirstLaunchState() {
        // A non-default choice, to see the defaults come back after erasing.
        runBlocking {
            TestApp.app.session.value
                .core.settings
                .setUsageDiagnostics(false, null)
        }
        openSettingsAt("row_erase")
        press("row_erase")
        compose.onNodeWithTag("dialog_erase").assertIsDisplayed()
        compose.onNode(hasText("own folders", substring = true)).assertIsDisplayed()
        compose.onNode(hasText("playlists", substring = true)).assertIsDisplayed()
        compose.onNodeWithTag("button_erase_continue").performClick()
        // Nothing is erased until the second, deliberate confirmation.
        assertEquals(false, TestApp.app.session.value.core.settings.current.value.usageDiagnostics.enabled)
        compose.onNodeWithTag("button_erase_confirm").performClick()

        compose.waitUntil(
            TIMEOUT_MS,
        ) { compose.onAllNodes(hasTestTag("empty_library")).fetchSemanticsNodes().isNotEmpty() }
        val core = TestApp.app.session.value.core
        runBlocking {
            TestApp.app.session.value
                .awaitStarted()
        }
        assertEquals(true, core.settings.current.value.usageDiagnostics.enabled)
        assertEquals(0, runBlocking { core.libraryCounts() }.items)
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
        const val EXPORT_TIMEOUT_MS = 60_000L
        const val SETTLE_MS = 1_000L
    }
}
