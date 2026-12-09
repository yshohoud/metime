package app.metime.android.library

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.metime.android.MainActivity
import app.metime.android.R
import app.metime.android.open.OpenTestItems
import app.metime.android.shell.TestApp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** T020 (FR-001, FR-040): the card's menu marks items finished and not finished, by touch and by TalkBack. */
@RunWith(AndroidJUnit4::class)
class CardMenuTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null
    private val res get() = TestApp.app.resources
    private lateinit var id: String

    @Before
    fun setUp() {
        TestApp.freshInstall()
        id = OpenTestItems.add("https://example.com/article")
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntil(
            TIMEOUT_MS,
        ) { compose.onAllNodes(hasTestTag("feed_item_$id")).fetchSemanticsNodes().isNotEmpty() }
    }

    @After
    fun tearDown() {
        scenario?.close()
        TestApp.freshInstall()
    }

    private fun menu(tag: String) {
        compose.onNodeWithTag("feed_item_$id").performTouchInput { longClick() }
        compose.onNodeWithTag(tag).performClick()
    }

    @Test
    fun theMenuMarksAnItemFinishedThenNotFinished() {
        menu("menu_mark_finished")
        compose.waitUntil(TIMEOUT_MS) { OpenTestItems.state(id) == "finished" }
        assertEquals(listOf("finished"), OpenTestItems.events(id))
        compose.waitUntil(TIMEOUT_MS) {
            runCatching {
                compose.onNodeWithTag("feed_item_$id").performTouchInput { longClick() }
                compose.onNodeWithTag("menu_mark_not_finished").performClick()
            }.isSuccess
        }
        compose.waitUntil(TIMEOUT_MS) { OpenTestItems.state(id) == "unplayed" }
        menu("menu_delete") // Delete is still there.
    }

    @Test
    fun screenReadersCanOpenAndUseTheMenuWithoutALongPress() {
        val node = compose.onNodeWithTag("feed_item_$id").fetchSemanticsNode()
        assertEquals(res.getString(R.string.open_item), node.config.getOrNull(SemanticsActions.OnClick)?.label)
        val actions =
            node.config
                .getOrNull(SemanticsActions.CustomActions)
                .orEmpty()
                .map { it.label }
        // Debug builds have playlists (feature 006, T001): "Add to playlist" comes before Delete.
        assertEquals(
            listOf(
                res.getString(R.string.mark_finished),
                res.getString(R.string.add_to_playlist),
                res.getString(R.string.delete_item),
            ),
            actions,
        )
        val markFinished = node.config.getOrNull(SemanticsActions.CustomActions)!!.first()
        compose.runOnUiThread { markFinished.action() }
        compose.waitUntil(TIMEOUT_MS) { OpenTestItems.state(id) == "finished" }
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
    }
}
