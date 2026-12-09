package app.metime.android.a11y

import androidx.compose.animation.EnterTransition
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.metime.android.MainActivity
import app.metime.android.shell.TestApp
import app.metime.android.theme.entrance
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * T055: Accessibility Test Framework checks (contrast, touch targets, labels) on every screen, a
 * label on every control, and no decorative motion when the system removes animations.
 */
@RunWith(AndroidJUnit4::class)
class AccessibilityTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun setUp() {
        TestApp.freshInstall()
        TestApp.openInMeTime()
    }

    @After
    fun tearDown() {
        scenario?.close()
        TestApp.freshInstall()
    }

    private fun launch(simulate: String? = null) {
        TestApp.simulateStartup(simulate)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodes(hasTestTag("empty_library")).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun everyAreaPassesTheAccessibilityChecks() {
        (compose as AndroidComposeTestRule<*, *>).enableAccessibilityChecks()
        // With the low-storage banner, so its button is checked too.
        launch(simulate = "low-storage")
        for (area in listOf("library", "playlists", "insights", "settings")) {
            compose.onNodeWithTag("nav_$area").performClick()
            compose.waitUntil(TIMEOUT_MS) {
                compose.onAllNodes(hasTestTag("empty_$area")).fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitForIdle()
            compose.onRoot().tryPerformAccessibilityChecks()
        }
    }

    /** Feature 004 T080 (FR-061, SC-008): the YouTube notice and viewer, and a post's viewer. */
    @Test
    fun theViewersPassTheAccessibilityChecks() {
        (compose as AndroidComposeTestRule<*, *>).enableAccessibilityChecks()
        val video =
            app.metime.android.open.OpenTestItems
                .add(
                    "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
                    "youtube",
                    app.metime.core.library.model.ItemKind.Video,
                    "A video",
                )
        app.metime.android.BuildVariantHooks.testEmbedPage =
            app.metime.android.open.FakePlayer
                .page()
        try {
            scenario = ActivityScenario.launch(MainActivity::class.java)
            compose.waitUntil(
                TIMEOUT_MS,
            ) { compose.onAllNodes(hasTestTag("feed_item_$video")).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("feed_item_$video").performClick()
            compose.waitUntil(TIMEOUT_MS) {
                runCatching {
                    compose
                        .onAllNodes(
                            hasTestTag("viewer_notice"),
                        ).fetchSemanticsNodes()
                        .isNotEmpty()
                }.getOrDefault(false)
            }
            compose.onRoot().tryPerformAccessibilityChecks()
            compose.onNodeWithTag("notice_continue").performClick()
            compose.waitUntil(
                TIMEOUT_MS,
            ) { compose.onAllNodes(hasTestTag("viewer_player")).fetchSemanticsNodes().isNotEmpty() }
            compose.onRoot().tryPerformAccessibilityChecks()
        } finally {
            app.metime.android.BuildVariantHooks.testEmbedPage = null
        }
    }

    @Test
    fun everyControlHasALabel() {
        launch(simulate = "low-storage")
        for (area in listOf("library", "playlists", "insights", "settings")) {
            compose.onNodeWithTag("nav_$area").performClick()
            compose.waitForIdle()
            val unlabelled =
                compose
                    .onAllNodes(hasClickAction() and !hasLabel(), useUnmergedTree = false)
                    .fetchSemanticsNodes()
            assertTrue(
                "$area has ${unlabelled.size} unlabelled controls: ${unlabelled.map { it.config.toString() }}",
                unlabelled.isEmpty(),
            )
        }
    }

    @Test
    fun noEntranceMotionWhenAnimationsAreRemoved() {
        assertEquals(EnterTransition.None, entrance(index = 2, reduceMotion = true))
        assertTrue(entrance(index = 2, reduceMotion = false) != EnterTransition.None)
    }

    private fun hasLabel() =
        SemanticsMatcher("has a text or content description") {
            it.config.contains(SemanticsProperties.Text) ||
                it.config.contains(SemanticsProperties.ContentDescription)
        }

    private companion object {
        const val TIMEOUT_MS = 10_000L
    }
}
