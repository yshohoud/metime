package app.metime.android.library

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.metime.android.MainActivity
import app.metime.android.library.SampleItemsInLibrary.id
import app.metime.android.open.OpenTestItems
import app.metime.android.shell.TestApp
import app.metime.core.library.model.ItemKind
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Library filters (feature 002, FR-020). In the sample, items 0, 7, 14… are finished; item 1 isn't. */
@RunWith(AndroidJUnit4::class)
class LibraryFilterTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun setUp() {
        TestApp.freshInstall()
        TestApp.sampleLibrary()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        waitFor("feed_item_${id(0)}")
    }

    @After
    fun tearDown() {
        scenario?.close()
        TestApp.freshInstall()
    }

    private fun shown(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(tag: String) = compose.waitUntil(TIMEOUT_MS) { shown(tag) }

    private fun choose(
        menu: String,
        option: String,
    ) {
        compose.onNodeWithTag(menu).performClick()
        waitFor("filter_option_$option")
        compose.onNodeWithTag("filter_option_$option").performClick()
        // The menu stays open for more choices.
        compose.onNodeWithTag("filter_option_$option").assertIsDisplayed()
        Espresso.pressBack()
        compose.waitUntil(TIMEOUT_MS) { !shown("filter_option_$option") }
    }

    /** Clear is last in the bar, which scrolls sideways: on a narrow screen it starts out of sight. */
    private fun clearFilters() {
        compose.onNodeWithTag("filter_clear").performScrollTo().performClick()
    }

    @Test
    fun aFilterListsOnlyWhatMatchesAndClearBringsTheRestBack() {
        choose("filter_status", "FINISHED")
        compose.waitUntil(TIMEOUT_MS) { shown("feed_item_${id(0)}") && !shown("feed_item_${id(1)}") }
        // The next finished item follows straight after.
        compose.onNodeWithTag("library_feed").performScrollToKey(id(7))
        compose.onNodeWithTag("feed_item_${id(7)}").assertIsDisplayed()

        clearFilters()
        // Back at the top, with everything.
        waitFor("feed_item_${id(0)}")
        compose.onNodeWithTag("feed_item_${id(0)}").assertIsDisplayed()
        // On a small screen the next card is below the fold.
        compose.onNodeWithTag("library_feed").performScrollToKey(id(1))
        compose.onNodeWithTag("feed_item_${id(1)}").assertIsDisplayed()
    }

    @Test
    fun choosingAFilterStartsFromTheTop() {
        repeat(SWIPES) { compose.onNodeWithTag("library_feed").performTouchInput { swipeUp() } }
        choose("filter_type", "VIDEO")
        waitFor("feed_item_${id(0)}")
        compose.onNodeWithTag("feed_item_${id(0)}").assertIsDisplayed()
    }

    /**
     * Item 26 is the newest that takes an hour. Item 3, a web link, is newer but its length isn't
     * known; no article takes an hour, so it's the first one listed once only articles are.
     */
    @Test
    fun unknownLengthsComeAfterTheKnownOnesAndSaySo() {
        choose("filter_length", "FROM_60_MIN")
        compose.waitUntil(TIMEOUT_MS) { shown("feed_item_${id(26)}") && !shown("feed_item_${id(3)}") }
        compose.onNodeWithTag("feed_item_${id(26)}").assertIsDisplayed()

        choose("filter_type", "ARTICLE")
        waitFor("feed_item_${id(3)}")
        compose
            .onNodeWithTag("feed_item_${id(3)}")
            .assertIsDisplayed()
            .assertContentDescriptionContains("Length unknown", substring = true)

        clearFilters()
        compose.waitUntil(TIMEOUT_MS) { shown("feed_item_${id(0)}") }
        compose.onNodeWithTag("library_feed").performScrollToKey(id(3))
        assertFalse(
            compose
                .onNodeWithTag("feed_item_${id(3)}")
                .fetchSemanticsNode()
                .config[SemanticsProperties.ContentDescription]
                .any { "Length unknown" in it },
        )
    }

    /**
     * The card at the top turns out to take 89 minutes, so it moves up among the known lengths: the
     * list stays where it was instead of following it (FR-004). No article in the sample takes an
     * hour, so items 3, 8, 12 and 13 come first, all of unknown length.
     */
    @Test
    fun learningTheTopCardsLengthKeepsThePlace() {
        choose("filter_type", "ARTICLE")
        choose("filter_length", "FROM_60_MIN")
        waitFor("feed_item_${id(3)}")
        compose.onNodeWithTag("library_feed").performScrollToIndex(2)
        compose.onNodeWithTag("feed_item_${id(12)}").assertIsDisplayed()

        OpenTestItems.setRawMetadata(id(12), """{"word_count":20000}""")
        // Any write makes the Library read again.
        OpenTestItems.add("https://example.com/v", "youtube", ItemKind.Video, "A video")

        compose.waitUntil(TIMEOUT_MS) { !displayed(id(12)) }
        compose.onNodeWithTag("feed_item_${id(8)}").assertIsDisplayed()
    }

    private fun displayed(id: String) = shown("feed_item_$id") && compose.onNodeWithTag("feed_item_$id").isDisplayed()

    /** One unfinished video: the sample is so large that every choice finds something. */
    @Test
    fun filtersThatMatchNothingSaySoAndCanBeCleared() {
        scenario?.close()
        TestApp.freshInstall()
        val video = OpenTestItems.add("https://example.com/v", "youtube", ItemKind.Video, "A video")
        scenario = ActivityScenario.launch(MainActivity::class.java)
        waitFor("feed_item_$video")
        choose("filter_status", "FINISHED")
        waitFor("library_no_matches")
        compose.onNodeWithTag("button_clear_filters").performClick()
        waitFor("feed_item_$video")
    }

    private companion object {
        const val TIMEOUT_MS = 15_000L
        const val SWIPES = 4
    }
}
