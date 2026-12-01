package app.metime.android.share

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.metime.android.MainActivity
import app.metime.android.R
import app.metime.android.shell.TestApp
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** T076a (invariant 6): shares set aside because they couldn't be saved are reported once in the Library. */
@RunWith(AndroidJUnit4::class)
class SetAsideSharesTest {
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

    private fun open() {
        scenario?.close()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntil(
            TIMEOUT_MS,
        ) { compose.onAllNodes(hasTestTag("nav_library")).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun aSetAsideShareIsReportedOnce() {
        // A share the inbox set aside, as a drain does after repeated failures.
        val aside = File(TestApp.app.filesDir, "metime/quarantine/inbox").apply { mkdirs() }
        File(aside, "x.json").writeText("{}")
        open()
        val text = TestApp.app.resources.getQuantityString(R.plurals.set_aside_shares, 1, 1)
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodes(hasTestTag("banner_set_aside_shares")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(text).assertExists()
        compose.onNodeWithText(TestApp.app.getString(R.string.dismiss)).performClick()
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodes(hasTestTag("banner_set_aside_shares")).fetchSemanticsNodes().isEmpty()
        }

        open()
        Thread.sleep(SETTLE_MS)
        compose.waitForIdle()
        assertTrue(
            "not reported again",
            compose.onAllNodes(hasTestTag("banner_set_aside_shares")).fetchSemanticsNodes().isEmpty(),
        )
        assertTrue("the share is still kept", File(aside, "x.json").exists())
        compose.onNodeWithTag("nav_library").assertExists()
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
        const val SETTLE_MS = 1_500L
    }
}
