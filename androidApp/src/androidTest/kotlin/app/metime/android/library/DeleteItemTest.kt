package app.metime.android.library

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.metime.android.MainActivity
import app.metime.android.R
import app.metime.android.library.SampleItemsInLibrary.NEWEST_TITLE
import app.metime.android.library.SampleItemsInLibrary.id
import app.metime.android.shell.TestApp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** T095 (FR-028–FR-031, SC-010): delete from the Library, with Undo, by touch and by TalkBack. */
@RunWith(AndroidJUnit4::class)
class DeleteItemTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null
    private val res get() = TestApp.app.resources

    @Before
    fun setUp() {
        TestApp.freshInstall()
        TestApp.sampleLibrary()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntil(
            TIMEOUT_MS,
        ) { compose.onAllNodes(hasTestTag("library_feed")).fetchSemanticsNodes().isNotEmpty() }
    }

    @After
    fun tearDown() {
        scenario?.close()
        TestApp.freshInstall()
    }

    private fun card(n: Int) = "feed_item_${id(n)}"

    private fun shown(n: Int) = compose.onAllNodes(hasTestTag(card(n))).fetchSemanticsNodes().isNotEmpty()

    private fun deletedInLibrary(n: Int): Boolean =
        TestApp.app.filesDir.resolve("metime/library.db").let {
            android.database.sqlite.SQLiteDatabase
                .openDatabase(
                    it.path,
                    null,
                    android.database.sqlite.SQLiteDatabase.OPEN_READONLY,
                ).use { db ->
                    db.rawQuery("SELECT deleted_at FROM content_item WHERE id = ?", arrayOf(id(n))).use { c ->
                        c.moveToFirst() &&
                            !c.isNull(0)
                    }
                }
        }

    @Test
    fun longPressDeleteHidesTheCardAndUndoBringsItBack() {
        compose.waitUntil(TIMEOUT_MS) { shown(0) }
        compose.onNodeWithTag(card(0)).performTouchInput { longClick() }
        compose.onNodeWithTag("menu_delete").performClick()
        compose.waitUntil(TIMEOUT_MS) { !shown(0) }
        assertEquals(true, deletedInLibrary(0))
        compose.onNodeWithText(res.getString(R.string.item_deleted, NEWEST_TITLE)).assertExists()

        compose.onNodeWithText(res.getString(R.string.undo)).performClick()
        compose.waitUntil(TIMEOUT_MS) { shown(0) }
        assertEquals(false, deletedInLibrary(0))
    }

    @Test
    fun theScreenReaderActionDeletes() {
        compose.waitUntil(TIMEOUT_MS) { shown(1) }
        val node = compose.onNodeWithTag(card(1)).fetchSemanticsNode()
        val delete =
            node.config
                .getOrNull(SemanticsActions.CustomActions)
                .orEmpty()
                .single { it.label == res.getString(R.string.delete_item) }
        compose.runOnUiThread { delete.action() }
        compose.waitUntil(TIMEOUT_MS) { !shown(1) }
        assertEquals(true, deletedInLibrary(1))
    }

    @Test
    fun twoDeletesUndoSeparately() {
        compose.waitUntil(TIMEOUT_MS) { shown(0) && shown(1) }
        for (n in listOf(0, 1)) {
            compose.onNodeWithTag(card(n)).performTouchInput { longClick() }
            compose.onNodeWithTag("menu_delete").performClick()
            compose.waitUntil(TIMEOUT_MS) { !shown(n) }
        }
        // The first offer is showing; undoing it brings back only the first item.
        compose.onNodeWithText(res.getString(R.string.undo)).performClick()
        compose.waitUntil(TIMEOUT_MS) { !deletedInLibrary(0) }
        assertEquals(true, deletedInLibrary(1), "the second stays deleted until its own Undo")
        compose.waitUntil(UNDO_TIMEOUT_MS) {
            compose
                .onAllNodes(
                    androidx.compose.ui.test
                        .hasText(res.getString(R.string.undo)),
                ).fetchSemanticsNodes()
                .isNotEmpty()
        }
        compose.onNodeWithText(res.getString(R.string.undo)).performClick()
        compose.waitUntil(TIMEOUT_MS) { !deletedInLibrary(1) }
        // The library has it back before the list redraws with it: wait until the list can reach it.
        compose.waitUntil(TIMEOUT_MS) { canScrollTo(id(1)) }
    }

    private fun canScrollTo(key: String): Boolean =
        try {
            compose.onNodeWithTag("library_feed").performScrollToKey(key)
            true
        } catch (_: IllegalArgumentException) {
            false
        }

    /** Batch 8 review: a queued second Undo gets its whole time once it appears. */
    @Test
    fun aQueuedUndoGetsItsFullTime() {
        compose.waitUntil(TIMEOUT_MS) { shown(0) && shown(1) }
        for (n in listOf(0, 1)) {
            compose.onNodeWithTag(card(n)).performTouchInput { longClick() }
            compose.onNodeWithTag("menu_delete").performClick()
            compose.waitUntil(TIMEOUT_MS) { !shown(n) }
        }
        val first = res.getString(R.string.item_deleted, NEWEST_TITLE)
        // The first offer ends on its own; then the second appears.
        compose.waitUntil(UNDO_TIMEOUT_MS) {
            compose
                .onAllNodes(
                    androidx.compose.ui.test
                        .hasText(first),
                ).fetchSemanticsNodes()
                .isEmpty()
        }
        Thread.sleep(HALF_OFFER_MS)
        compose.onNodeWithText(res.getString(R.string.undo)).assertExists()
    }

    private companion object {
        /** Half of the 10 s offer: before the fix the second offer was gone about 1 s after it appeared. */
        const val HALF_OFFER_MS = 5_000L
        const val TIMEOUT_MS = 10_000L
        const val UNDO_TIMEOUT_MS = 15_000L
    }
}

private fun assertEquals(
    expected: Boolean,
    actual: Boolean,
    message: String,
) = org.junit.Assert.assertEquals(message, expected, actual)
