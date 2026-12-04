package app.metime.android.library

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.metime.android.MainActivity
import app.metime.android.library.SampleItemsInLibrary.id
import app.metime.android.shell.TestApp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** T018: every saved item, newest first, with its details (US1, FR-001–FR-008, FR-013, FR-014). */
@RunWith(AndroidJUnit4::class)
class LibraryScreenTest {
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
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodes(hasTestTag("library_feed")).fetchSemanticsNodes().isNotEmpty() ||
                compose.onAllNodes(hasTestTag("empty_library")).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun card(n: Int): SemanticsNodeInteraction {
        val tag = "feed_item_${id(n)}"
        compose.waitUntil(TIMEOUT_MS) {
            runCatching { compose.onNodeWithTag("library_feed").performScrollToKey(id(n)) }.isSuccess &&
                compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
        }
        return compose.onNodeWithTag(tag)
    }

    private fun SemanticsNodeInteraction.label(): String =
        fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.ContentDescription)
            ?.joinToString()
            .orEmpty()

    @Test
    fun anEmptyLibraryShowsTheEmptyState() {
        open()
        compose.onNodeWithTag("empty_library").assertIsDisplayed()
    }

    @Test
    fun itemsAreListedNewestFirst() {
        TestApp.sampleLibrary()
        open()
        // Both are on a phone's first screen; no scrolling, which would move them.
        val tags = listOf("feed_item_${id(0)}", "feed_item_${id(1)}")
        compose.waitUntil(
            TIMEOUT_MS,
        ) { tags.all { compose.onAllNodes(hasTestTag(it)).fetchSemanticsNodes().isNotEmpty() } }
        val first = compose.onNodeWithTag(tags[0]).fetchSemanticsNode().boundsInRoot
        val second = compose.onNodeWithTag(tags[1]).fetchSemanticsNode().boundsInRoot
        assertTrue("newest first: $first above $second", first.top < second.top)
    }

    @Test
    fun aCardSaysWhatItIsWhereItCameFromAndHowFarAlongItIs() {
        TestApp.sampleLibrary()
        open()
        val newest = card(SampleItemsInLibrary.NEWEST).label()
        // FR-017 order: title, kind, source, length, progress, saved time, notes.
        val parts = listOf(SampleItemsInLibrary.NEWEST_TITLE, "video", "YouTube", "finished", "saved", "has notes")
        val positions = parts.map { newest.indexOf(it, ignoreCase = true) }
        assertTrue("all parts in \"$newest\"", positions.all { it >= 0 })
        assertEquals("in order: \"$newest\"", positions.sorted(), positions)

        val podcast = card(SampleItemsInLibrary.PODCAST_IN_PROGRESS).label()
        assertTrue(podcast, podcast.contains("podcast", ignoreCase = true))
        assertTrue(podcast, podcast.contains("70% played", ignoreCase = true))

        val link = card(SampleItemsInLibrary.IN_PROGRESS_LINK).label()
        assertTrue(link, link.contains("started", ignoreCase = true))
    }

    @Test
    fun anUnavailableItemExplainsWhyWhenTapped() {
        TestApp.sampleLibrary()
        open()
        val unavailable = card(SampleItemsInLibrary.UNAVAILABLE)
        assertTrue(unavailable.label(), unavailable.label().contains("unavailable", ignoreCase = true))
        unavailable.performClick()
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodes(hasTestTag("dialog_unavailable")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("dialog_unavailable").assertIsDisplayed()
    }

    /** Feature 004 FR-001 (replacing 002 FR-013): an available card opens when tapped. */
    @Test
    fun tappingAnAvailableItemOpensIt() {
        TestApp.sampleLibrary()
        open()
        val newest = card(SampleItemsInLibrary.NEWEST)
        val click =
            newest.fetchSemanticsNode().config.getOrNull(
                androidx.compose.ui.semantics.SemanticsActions.OnClick,
            )
        assertEquals(TestApp.app.getString(app.metime.android.R.string.open_item), click?.label)
        assertTrue(compose.onAllNodes(hasTestTag("dialog_unavailable")).fetchSemanticsNodes().isEmpty())
        card(SampleItemsInLibrary.NEWEST).assertExists()
    }

    /** FR-012, FR-004: coming back to the Library keeps the item that was at the top. */
    @Test
    fun comingBackToTheLibraryKeepsThePlace() {
        TestApp.sampleLibrary()
        open()
        listOf(0, 150).forEach { n ->
            scrollToKey(n)
            compose.waitForIdle()
            compose.onNodeWithTag("nav_playlists").performClick()
            compose.waitForIdle()
            compose.onNodeWithTag("nav_library").performClick()
            compose.waitUntil(
                TIMEOUT_MS,
            ) { compose.onAllNodes(hasTestTag("library_feed")).fetchSemanticsNodes().isNotEmpty() }
            Thread.sleep(SETTLE_MS)
            compose.waitForIdle()
            val top = firstVisibleTag()
            assertEquals("item $n still at the top", "feed_item_${id(n)}", top)
        }
    }

    /** FR-004: an item added while the Library is open appears without moving what's on screen. */
    @Test
    fun anItemAddedWhileOpenDoesNotMoveTheScreen() {
        TestApp.sampleLibrary()
        open()
        compose.onNodeWithTag("library_feed").performScrollToKey(id(40))
        compose.waitForIdle()
        kotlinx.coroutines.runBlocking {
            TestApp.app.session.value.core.items
                .add(
                    app.metime.core.feed.NewItem(
                        app.metime.core.library.model.ItemKind.Video,
                        "youtube",
                        "https://example.com/new",
                        "New",
                        null,
                        60,
                    ),
                )
        }
        Thread.sleep(SETTLE_MS)
        compose.waitForIdle()
        assertEquals("feed_item_${id(40)}", firstVisibleTag())
    }

    /** Scrolls until item [n] is loaded (paging loads more as the end comes near), then to it. */
    private fun scrollToKey(n: Int) {
        val feed = compose.onNodeWithTag("library_feed")
        compose.waitUntil(SCROLL_TIMEOUT_MS) {
            val found = runCatching { feed.performScrollToKey(id(n)) }.isSuccess
            if (!found) feed.performTouchInput { swipeUp() }
            found
        }
    }

    /**
     * The topmost card that starts on screen, by test tag. The grid's top padding clears the status
     * bar, so the bottom of the card above the top one shows in that strip; it doesn't count. Cards
     * the grid has composed but not placed (prefetched or kept for reuse) report a top of 0, so they
     * don't count either.
     */
    private fun firstVisibleTag(): String? =
        compose
            .onAllNodes(
                androidx.compose.ui.test.SemanticsMatcher("card") {
                    it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("feed_item_") ==
                        true
                },
            ).fetchSemanticsNodes()
            .filter { it.layoutInfo.isPlaced && it.positionInRoot.y >= 0 } // Unclipped, unlike boundsInRoot.
            .minByOrNull { it.positionInRoot.y }
            ?.config
            ?.getOrNull(SemanticsProperties.TestTag)

    /** Regression: paging's cached pages once kept the session open, so restart and erase never finished. */
    @Test
    fun restartingAfterTheLibraryWasShownFinishes() {
        TestApp.sampleLibrary()
        open()
        card(SampleItemsInLibrary.NEWEST)
        kotlinx.coroutines.runBlocking {
            assertTrue(
                "restart finished in time",
                kotlinx.coroutines.withTimeoutOrNull(TIMEOUT_MS) {
                    TestApp.app.restartCore().await()
                    true
                } == true,
            )
        }
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
        const val SETTLE_MS = 1_500L
        const val SCROLL_TIMEOUT_MS = 60_000L
    }
}
