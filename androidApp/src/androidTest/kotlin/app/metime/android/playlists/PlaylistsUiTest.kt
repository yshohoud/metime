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
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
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

    /** Feedback 2026-12-10: holding an entry's grab handle and dragging it moves the entry. */
    @Test
    fun anEntryMovesByDraggingItsHandle() {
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

        // Hold the handle, then drag it past the next row's middle.
        val rowHeight =
            compose
                .onNodeWithTag("playlist_entry_$first")
                .fetchSemanticsNode()
                .size.height
        compose.onNodeWithTag("playlist_drag_$first").performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 200)
            repeat(10) { step ->
                moveTo(
                    center +
                        androidx.compose.ui.geometry
                            .Offset(0f, rowHeight * 1.4f * (step + 1) / 10),
                )
            }
            up()
        }
        compose.waitUntil(TIMEOUT_MS) { entryTitles(playlistId) == listOf("Two", "One", "Three") }
        compose.onNode(hasTestTag("menu_remove")).assertDoesNotExist()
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
