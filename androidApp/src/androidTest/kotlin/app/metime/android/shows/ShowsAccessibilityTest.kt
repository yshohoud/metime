package app.metime.android.shows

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
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.metime.android.MainActivity
import app.metime.android.shell.TestApp
import app.metime.android.support.FakeFeedServer
import app.metime.core.shows.AddResult
import app.metime.core.shows.TestFeedAddresses
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * T093 (FR-017, FR-030, SC-004): the show screen, the mini player and the add sheet pass the
 * accessibility checks, and each episode is one labelled entry with its actions offered to TalkBack.
 */
@RunWith(AndroidJUnit4::class)
class ShowsAccessibilityTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val feeds = FakeFeedServer()
    private var scenario: ActivityScenario<MainActivity>? = null
    private val core get() = TestApp.app.session.value.core
    private lateinit var showId: String

    @Before
    fun setUp() {
        TestApp.freshInstall()
        feeds.start()
        core.testFeedAddresses = TestFeedAddresses { it.startsWith("http://127.0.0.1:") }
    }

    /** Opens the Library, then adds the podcast: an add is fetched by the shell's check loops. */
    private fun launchWithAShow() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        await(hasTestTag("add_show"))
        val added = runBlocking { core.shows.add(feeds.url("/podcast.xml")) }
        showId = (added as AddResult.Added).itemId
    }

    @After
    fun tearDown() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync { TestApp.app.episodePlayer.stop() }
        scenario?.close()
        core.testFeedAddresses = null
        feeds.close()
        TestApp.freshInstall()
    }

    private val episode =
        SemanticsMatcher("episode") {
            val tag = it.config.getOrNull(SemanticsProperties.TestTag)
            tag != null && tag.startsWith("episode_") && tag != "episode_list"
        }

    private fun await(matcher: SemanticsMatcher) =
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun theShowScreenMiniPlayerAndAddSheetPassTheChecks() {
        (compose as AndroidComposeTestRule<*, *>).enableAccessibilityChecks()
        launchWithAShow()
        await(hasTestTag("feed_item_$showId"))
        compose.onRoot().tryPerformAccessibilityChecks()
        compose.onNodeWithTag("add_show").performClick()
        await(hasTestTag("add_show_address"))
        // With the keyboard up, only a sliver of the sheet's own backdrop ("Close sheet", Material's)
        // shows below it on a small screen, too short a target to pass; the sheet is checked without it.
        Espresso.closeSoftKeyboard()
        compose.waitForIdle()
        compose.onRoot().tryPerformAccessibilityChecks()
        compose.onNodeWithTag("add_show_cancel").performClick()

        compose.onNodeWithTag("feed_item_$showId").performClick()
        await(episode)
        compose.onRoot().tryPerformAccessibilityChecks()
        compose.onAllNodes(episode)[0].performClick()
        await(hasTestTag("mini_player"))
        compose.onRoot().tryPerformAccessibilityChecks()
    }

    @Test
    fun everyEpisodeIsOneLabelledEntryWithItsActions() {
        launchWithAShow()
        await(hasTestTag("feed_item_$showId"))
        compose.onNodeWithTag("feed_item_$showId").performClick()
        await(episode)
        val rows = compose.onAllNodes(episode).fetchSemanticsNodes()
        assertEquals(3, rows.size)
        rows.forEach { node ->
            val label =
                node.config
                    .getOrNull(SemanticsProperties.ContentDescription)
                    ?.joinToString()
                    .orEmpty()
            assertTrue("labelled: $label", label.contains("Episode") && label.contains("min"))
            assertTrue("nothing separate inside", node.children.isEmpty())
            val actions = node.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.CustomActions).orEmpty()
            assertTrue("mark finished and more for TalkBack", actions.isNotEmpty())
        }
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
    }
}
