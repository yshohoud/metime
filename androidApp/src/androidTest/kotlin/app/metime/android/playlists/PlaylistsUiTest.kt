package app.metime.android.playlists

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.metime.android.MainActivity
import app.metime.android.R
import app.metime.android.open.OpenTestItems
import app.metime.android.shell.TestApp
import app.metime.core.playlists.EntryTarget
import app.metime.core.playlists.PlaylistCreateResult
import app.metime.core.playlists.PlaylistTarget
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * T023 (Story 1, Story 4): a playlist is made in the Playlists tab, an item is added from its Library
 * card, entries are moved by TalkBack's actions, and removed with Undo. Debug builds have playlists.
 */
@RunWith(AndroidJUnit4::class)
class PlaylistsUiTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null
    private val core get() = TestApp.app.session.value.core
    private val res get() = TestApp.app.resources

    @Before
    fun setUp() {
        TestApp.freshInstall()
    }

    @After
    fun tearDown() {
        scenario?.close()
        TestApp.freshInstall()
    }

    private fun launch() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.awaitTag("nav_playlists")
    }

    private fun entryTitles(playlistId: String): List<String> =
        runBlocking {
            core.playlists.entries(playlistId).entries.map { entry ->
                when (val target = entry.target) {
                    is EntryTarget.Item -> target.item.title
                    is EntryTarget.Episode -> target.episode.title
                }
            }
        }

    @Test
    fun aPlaylistIsMadeAndAnItemAddedFromItsCard() {
        val id = OpenTestItems.add("https://example.com/article", title = "Slow mornings")
        launch()
        compose.onNodeWithTag("nav_playlists").performClick()
        compose.awaitTag("empty_playlists")
        compose.onNodeWithTag("playlist_new").performClick()
        compose.awaitTag("playlist_name_field")
        compose.onNodeWithTag("playlist_name_field").performTextInput("Commute")
        compose.onNodeWithTag("playlist_name_confirm").performClick()
        // The row reads as one label: "Commute, 0 items".
        compose.awaitNode(hasContentDescription("Commute", substring = true))

        compose.onNodeWithTag("nav_library").performClick()
        compose.awaitTag("feed_item_$id")
        compose.onNodeWithTag("feed_item_$id").performTouchInput { longClick() }
        compose.onNodeWithTag("menu_add_to_playlist").performClick()
        compose.awaitTag("add_to_playlist_sheet")
        compose.onNode(hasText("Commute")).performClick()
        compose.awaitNode(hasText(res.getString(R.string.added_to_playlist, "Commute")))
        val playlist =
            runBlocking {
                core.playlists
                    .list()
                    .first()
                    .single()
            }
        assertEquals(listOf("Slow mornings"), entryTitles(playlist.id))

        // Adding it again says so, and adds nothing (FR-011).
        compose.onNodeWithTag("feed_item_$id").performTouchInput { longClick() }
        compose.onNodeWithTag("menu_add_to_playlist").performClick()
        compose.awaitTag("add_to_playlist_sheet")
        compose.onNode(hasText("Commute")).performClick()
        compose.awaitNode(hasText(res.getString(R.string.already_in_playlist, "Commute")))
        assertEquals(1, entryTitles(playlist.id).size)
    }

    @Test
    fun entriesMoveByScreenReaderActionsAndARemovalCanBeUndone() {
        val ids =
            listOf(
                "One",
                "Two",
                "Three",
            ).map { OpenTestItems.add("https://example.com/${it.lowercase()}", title = it) }
        val playlistId =
            runBlocking {
                TestApp.app.session.value
                    .awaitStarted()
                val created = core.playlists.create("Evening") as PlaylistCreateResult.Created
                ids.forEach { core.playlists.add(created.playlistId, PlaylistTarget.Item(it)) }
                created.playlistId
            }
        launch()
        compose.onNodeWithTag("nav_playlists").performClick()
        compose.awaitTag("playlist_$playlistId")
        compose.onNodeWithTag("playlist_$playlistId").performClick()
        compose.awaitTag("playlist_screen")
        val first =
            runBlocking {
                core.playlists
                    .entries(playlistId)
                    .entries
                    .first()
                    .id
            }
        compose.awaitTag("playlist_entry_$first")

        compose.onNodeWithTag("playlist_entry_$first").customAction(res.getString(R.string.playlist_move_down))
        compose.waitUntil(TIMEOUT_MS) { entryTitles(playlistId) == listOf("Two", "One", "Three") }

        compose.onNodeWithTag("playlist_entry_$first").customAction(res.getString(R.string.playlist_remove))
        compose.waitUntil(TIMEOUT_MS) { entryTitles(playlistId) == listOf("Two", "Three") }
        compose.awaitNode(hasText(res.getString(R.string.undo)))
        compose.onNode(hasText(res.getString(R.string.undo))).performClick()
        compose.waitUntil(TIMEOUT_MS) { entryTitles(playlistId) == listOf("Two", "One", "Three") }
    }

    /**
     * Feedback 2026-12-10/11: holding an entry's grab handle and dragging it moves the entry; while
     * it's held, the others make room and show the new order.
     */
    @Test
    fun anEntryMovesByDraggingItsHandleAndTheOthersMakeRoom() {
        val ids =
            listOf(
                "One",
                "Two",
                "Three",
            ).map { OpenTestItems.add("https://example.com/${it.lowercase()}", title = it) }
        val playlistId =
            runBlocking {
                TestApp.app.session.value
                    .awaitStarted()
                val created = core.playlists.create("Evening") as PlaylistCreateResult.Created
                ids.forEach { core.playlists.add(created.playlistId, PlaylistTarget.Item(it)) }
                created.playlistId
            }
        launch()
        compose.onNodeWithTag("nav_playlists").performClick()
        compose.awaitTag("playlist_$playlistId")
        compose.onNodeWithTag("playlist_$playlistId").performClick()
        compose.awaitTag("playlist_screen")
        val first =
            runBlocking {
                core.playlists
                    .entries(playlistId)
                    .entries
                    .first()
                    .id
            }
        compose.awaitTag("playlist_entry_$first")

        val (second, third) =
            runBlocking {
                core.playlists
                    .entries(playlistId)
                    .entries
                    .drop(1)
                    .map { it.id }
            }

        fun top(id: String) =
            compose
                .onNodeWithTag("playlist_entry_$id")
                .fetchSemanticsNode()
                .boundsInRoot.top
        val tops = listOf(first, second, third).map(::top)
        val rowHeight =
            compose
                .onNodeWithTag("playlist_entry_$first")
                .fetchSemanticsNode()
                .size.height

        // Hold the handle and drag it over the third row, without letting go.
        compose.onNodeWithTag("playlist_drag_$first").performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 200)
            repeat(20) { step -> moveTo(center + Offset(0f, rowHeight * 2.2f * (step + 1) / 20)) }
        }
        // The others make room: the new order shows before anything is saved (feedback 2026-12-11).
        compose.waitUntil(TIMEOUT_MS) { top(second) == tops[0] && top(third) == tops[1] }
        assertEquals(listOf("One", "Two", "Three"), entryTitles(playlistId))

        compose.onNodeWithTag("playlist_drag_$first").performTouchInput { up() }
        compose.waitUntil(TIMEOUT_MS) { entryTitles(playlistId) == listOf("Two", "Three", "One") }
        compose.onNode(hasTestTag("menu_remove")).assertDoesNotExist()
    }

    /** Opens a new playlist of items titled [titles]; returns its id and its entry ids in order. */
    private fun openPlaylist(titles: List<String>): Pair<String, List<String>> {
        val ids = titles.map { OpenTestItems.add("https://example.com/${it.lowercase()}", title = it) }
        val playlistId =
            runBlocking {
                TestApp.app.session.value
                    .awaitStarted()
                val created = core.playlists.create("Evening") as PlaylistCreateResult.Created
                ids.forEach { core.playlists.add(created.playlistId, PlaylistTarget.Item(it)) }
                created.playlistId
            }
        launch()
        compose.onNodeWithTag("nav_playlists").performClick()
        compose.awaitTag("playlist_$playlistId")
        compose.onNodeWithTag("playlist_$playlistId").performClick()
        compose.awaitTag("playlist_screen")
        val entries =
            runBlocking {
                core.playlists
                    .entries(playlistId)
                    .entries
                    .map { it.id }
            }
        compose.awaitTag("playlist_entry_${entries.first()}")
        return playlistId to entries
    }

    /** Holds [entryId]'s handle, drags it [rows] rows (negative: up) and lets go. */
    private fun dragHandle(
        entryId: String,
        rows: Float,
    ) {
        val rowHeight =
            compose
                .onNodeWithTag("playlist_entry_$entryId")
                .fetchSemanticsNode()
                .size.height
        compose.onNodeWithTag("playlist_drag_$entryId").performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 200)
            repeat(20) { step -> moveTo(center + Offset(0f, rowHeight * rows * (step + 1) / 20)) }
            up()
        }
    }

    /** Review: a second drag on the same screen starts from the saved order, not the first one. */
    @Test
    fun aSecondDragStartsFromTheNewOrder() {
        val (playlistId, entries) = openPlaylist(listOf("One", "Two", "Three"))
        dragHandle(entries[0], rows = 2.2f)
        compose.waitUntil(TIMEOUT_MS) { entryTitles(playlistId) == listOf("Two", "Three", "One") }
        compose.waitForIdle()

        dragHandle(entries[1], rows = 1.2f)
        compose.waitUntil(TIMEOUT_MS) { entryTitles(playlistId) == listOf("Three", "Two", "One") }
    }

    /** Review: with the list scrolled past its header, a drag moves the entry where it's let go. */
    @Test
    fun aDragInAScrolledPlaylistLandsWhereItIsLetGo() {
        val titles = (0 until 30).map { "E%02d".format(it) }
        val (playlistId, entries) = openPlaylist(titles)
        // The header is item 0, so entry 10 is item 11: scroll it to the top.
        compose.onNodeWithTag("playlist_entries").performScrollToIndex(11)
        compose.awaitTag("playlist_entry_${entries[10]}")

        dragHandle(entries[10], rows = 1.4f)
        val down = titles.toMutableList().apply { add(11, removeAt(10)) }
        compose.waitUntil(TIMEOUT_MS) { entryTitles(playlistId) == down }
        compose.waitForIdle()

        dragHandle(entries[12], rows = -1.4f)
        val up = down.toMutableList().apply { add(11, removeAt(12)) }
        compose.waitUntil(TIMEOUT_MS) { entryTitles(playlistId) == up }
    }

    /** Review: holding an entry still at the bottom edge keeps the list scrolling. */
    @Test
    fun anEntryHeldAtTheBottomEdgeKeepsTheListScrolling() {
        val titles = (0 until 30).map { "E%02d".format(it) }
        val (playlistId, entries) = openPlaylist(titles)
        val list = compose.onNodeWithTag("playlist_entries").fetchSemanticsNode().boundsInRoot
        val handle = compose.onNodeWithTag("playlist_drag_${entries[0]}").fetchSemanticsNode().boundsInRoot
        compose.onNodeWithTag("playlist_drag_${entries[0]}").performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 200)
            // The finger just inside the list's bottom edge, in the handle's own coordinates.
            val edge = list.bottom - handle.top - 2f
            repeat(20) { step -> moveTo(Offset(center.x, center.y + (edge - center.y) * (step + 1) / 20)) }
        }
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodes(hasTestTag("playlist_entry_${entries[25]}")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("playlist_drag_${entries[0]}").performTouchInput { up() }
        compose.waitUntil(TIMEOUT_MS) { entryTitles(playlistId).indexOf("E00") > 15 }
    }

    /** Review: holding a row that's partly off screen, without moving, scrolls nothing and moves nothing. */
    @Test
    fun aRowHeldStillAtTheEdgeStaysPut() {
        val titles = (0 until 30).map { "E%02d".format(it) }
        val (playlistId, entries) = openPlaylist(titles)
        compose.onNodeWithTag("playlist_entries").performScrollToIndex(11)
        compose.awaitTag("playlist_entry_${entries[10]}")
        // Scroll a little further, slowly (no fling), so entry 10's row is cut off at the top edge.
        compose.onNodeWithTag("playlist_entries").performTouchInput {
            down(center)
            // Past the touch slop, then about a third of a row.
            val step = 1.dp.toPx()
            repeat((viewConfiguration.touchSlop / step).toInt() + 24) {
                advanceEventTime(50)
                moveBy(Offset(0f, -step))
            }
            advanceEventTime(500)
            up()
        }
        compose.waitForIdle()
        compose.onNodeWithTag("playlist_drag_${entries[10]}").performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 200)
        }
        compose.mainClock.advanceTimeBy(2_000)
        compose.onNodeWithTag("playlist_drag_${entries[10]}").performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(titles, entryTitles(playlistId))
    }

    /** Review: held at the top edge of a scrolled playlist, an entry is carried up the list. */
    @Test
    fun anEntryHeldAtTheTopEdgeIsCarriedUp() {
        val titles = (0 until 30).map { "E%02d".format(it) }
        val (playlistId, entries) = openPlaylist(titles)
        compose.onNodeWithTag("playlist_entries").performScrollToIndex(21)
        compose.awaitTag("playlist_entry_${entries[22]}")
        val list = compose.onNodeWithTag("playlist_entries").fetchSemanticsNode().boundsInRoot
        val handle = compose.onNodeWithTag("playlist_drag_${entries[22]}").fetchSemanticsNode().boundsInRoot
        compose.onNodeWithTag("playlist_drag_${entries[22]}").performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 200)
            val edge = list.top - handle.top + 2f
            repeat(20) { step -> moveTo(Offset(center.x, center.y + (edge - center.y) * (step + 1) / 20)) }
        }
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodes(hasTestTag("playlist_entry_${entries[0]}")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("playlist_drag_${entries[22]}").performTouchInput { up() }
        compose.waitUntil(TIMEOUT_MS) { entryTitles(playlistId).indexOf("E22") in 0..10 }
    }

    /** Android review: Delete from the playlist's own screen still offers Undo (FR-003, Story 5). */
    @Test
    fun deletingFromThePlaylistScreenCanBeUndone() {
        val playlistId =
            runBlocking {
                TestApp.app.session.value
                    .awaitStarted()
                (core.playlists.create("Gone soon") as PlaylistCreateResult.Created).playlistId
            }
        launch()
        compose.onNodeWithTag("nav_playlists").performClick()
        compose.awaitTag("playlist_$playlistId")
        compose.onNodeWithTag("playlist_$playlistId").performClick()
        compose.awaitTag("playlist_menu")
        compose.onNodeWithTag("playlist_menu").performClick()
        compose.onNodeWithTag("menu_playlist_delete").performClick()
        compose.awaitNode(hasText(res.getString(R.string.undo)))
        compose.onNode(hasText(res.getString(R.string.undo))).performClick()
        compose.waitUntil(TIMEOUT_MS) {
            runBlocking {
                core.playlists
                    .list()
                    .first()
                    .any { it.id == playlistId }
            }
        }
    }

    /** Device check: the playlists list and a playlist's top row sit below the status bar (edge to edge). */
    @Test
    fun playlistScreensStayClearOfTheStatusBar() {
        val playlistId =
            runBlocking {
                TestApp.app.session.value
                    .awaitStarted()
                (core.playlists.create("Below the clock") as PlaylistCreateResult.Created).playlistId
            }
        launch()
        var statusBar = 0
        scenario!!.onActivity { activity ->
            statusBar =
                ViewCompat
                    .getRootWindowInsets(activity.window.decorView)
                    ?.getInsets(WindowInsetsCompat.Type.statusBars())
                    ?.top ?: 0
        }
        assert(statusBar > 0) { "the test device has no status bar" }

        fun top(tag: String) =
            compose
                .onNodeWithTag(tag)
                .fetchSemanticsNode()
                .boundsInWindow.top
        compose.onNodeWithTag("nav_playlists").performClick()
        compose.awaitTag("playlist_$playlistId")
        assert(top("playlist_$playlistId") >= statusBar) { "the first playlist is under the status bar" }
        compose.onNodeWithTag("playlist_$playlistId").performClick()
        compose.awaitTag("playlist_back")
        assert(top("playlist_back") >= statusBar) { "the back button is under the status bar" }
        assert(top("playlist_title") >= statusBar) { "the title is under the status bar" }
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
    }
}

private fun SemanticsNodeInteraction.customAction(label: String) {
    val action =
        fetchSemanticsNode()
            .config
            .getOrNull(SemanticsActions.CustomActions)
            .orEmpty()
            .single { it.label == label }
    androidx.test.platform.app.InstrumentationRegistry
        .getInstrumentation()
        .runOnMainSync { action.action() }
}

private fun ComposeTestRule.awaitTag(tag: String) = awaitNode(hasTestTag(tag))

private fun ComposeTestRule.awaitNode(matcher: androidx.compose.ui.test.SemanticsMatcher) =
    waitUntil(10_000L) { onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
