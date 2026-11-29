package app.metime.android.debug

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.metime.android.MainActivity
import app.metime.android.shell.TestApp
import org.junit.After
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
        compose.onNodeWithTag("debug_menu_entry").performClick()
        compose.onNodeWithText("Load sample library (10,000 items)").performScrollTo().performClick()

        compose.waitUntil(
            TIMEOUT_MS,
        ) { compose.onAllNodes(hasTestTag("debug_result")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Sample library loaded").assertIsDisplayed()
        // Formatted the same way the app formats it, so the test passes in any device locale.
        val tenThousand = NumberFormat.getIntegerInstance().format(10_000)
        compose.onNode(hasText("$tenThousand items", substring = true)).assertIsDisplayed()
        compose.onNode(hasText("2 playlists", substring = true)).assertIsDisplayed()
        compose.onNode(hasText("$tenThousand notes", substring = true)).assertIsDisplayed()
    }

    private companion object {
        const val TIMEOUT_MS = 30_000L
    }
}
