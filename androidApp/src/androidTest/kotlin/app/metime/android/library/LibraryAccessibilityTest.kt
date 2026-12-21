package app.metime.android.library

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.metime.android.MainActivity
import app.metime.android.shell.TestApp
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** T039: the Library passes the accessibility checks, and every card is one labelled entry (FR-017, SC-004). */
@RunWith(AndroidJUnit4::class)
class LibraryAccessibilityTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun setUp() {
        TestApp.freshInstall()
        TestApp.sampleLibrary()
    }

    @After
    fun tearDown() {
        scenario?.close()
        TestApp.freshInstall()
    }

    private val card =
        SemanticsMatcher("card") {
            it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("feed_item_") ==
                true
        }

    @Test
    fun theLibraryPassesTheAccessibilityChecks() {
        (compose as AndroidComposeTestRule<*, *>).enableAccessibilityChecks()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(card).fetchSemanticsNodes().isNotEmpty() }
        compose.onRoot().tryPerformAccessibilityChecks()
        repeat(SWIPES) { compose.onNodeWithTag("library_feed").performTouchInput { swipeUp() } }
        compose.waitForIdle()
        compose.onRoot().tryPerformAccessibilityChecks()
    }

    @Test
    fun theFiltersPassTheAccessibilityChecksWhenOneIsChosen() {
        (compose as AndroidComposeTestRule<*, *>).enableAccessibilityChecks()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(card).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("filter_status").performClick()
        compose.onNodeWithTag("filter_option_FINISHED").performClick()
        Espresso.pressBack()
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodes(hasTestTag("filter_option_FINISHED")).fetchSemanticsNodes().isEmpty() &&
                compose.onAllNodes(card).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onRoot().tryPerformAccessibilityChecks()
    }

    @Test
    fun everyCardIsOneLabelledEntryWithNothingFocusableInside() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(card).fetchSemanticsNodes().isNotEmpty() }
        val cards = compose.onAllNodes(card).fetchSemanticsNodes()
        cards.forEach { node ->
            val label =
                node.config
                    .getOrNull(SemanticsProperties.ContentDescription)
                    ?.joinToString()
                    .orEmpty()
            assertTrue("labelled: ${node.config}", label.split(", ").size >= MIN_PARTS)
            assertTrue("nothing separate inside", node.children.isEmpty())
        }
        assertTrue(compose.onAllNodes(hasTestTag("library_feed")).fetchSemanticsNodes().isNotEmpty())
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
        const val SWIPES = 5

        /** Title, kind, source and saved time at least. */
        const val MIN_PARTS = 4
    }
}
