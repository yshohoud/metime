package app.metime.android.share

import app.metime.android.shell.AppExport
import app.metime.android.shell.TestApp
import app.metime.core.feed.DeleteResult
import app.metime.core.feed.UndoResult
import app.metime.core.lookup.LookupStep
import kotlinx.coroutines.runBlocking

/**
 * What was saved, as the running app sees it: its export and its lookup queue (test code only;
 * tests never open the library file themselves).
 */
object LibraryRows {
    data class Item(
        val id: String,
        val url: String?,
        val title: String,
        val sharedText: String?,
        val sharedFromApp: String? = null,
        val sharedFromBasis: String? = null,
    )

    /** Live items, most recently saved first. */
    fun items(): List<Item> =
        AppExport.read().items.map {
            Item(
                it.id,
                it.url,
                it.title,
                it.sharedText,
                it.sharedFromApp,
                it.sharedFromBasis,
            )
        }

    /**
     * Whether [id]'s details are still pending, as the app tells: Undo after a delete queues the details
     * lookup again only while they are (LibraryItems.undoDelete). Deletes, restores and hands out what's
     * due (each counts as an attempt), so call it only at the end of a test.
     */
    fun detailsStillPending(id: String): Boolean =
        runBlocking {
            val session = TestApp.app.session.value
            session.awaitStarted()
            val core = session.core
            check(core.items.delete(id) == DeleteResult.Deleted) { "not deleted" }
            check(core.items.undoDelete(id) == UndoResult.Restored) { "not restored" }
            core.lookups.due(limit = 1_000).any { it.itemId == id && it.step != LookupStep.KEEP_PICTURE }
        }

    /** When the app's next details lookup is due, as its lookup worker sees it; null when none is waiting. */
    fun nextLookupDueAt(): Long? =
        runBlocking {
            val session = TestApp.app.session.value
            session.awaitStarted()
            session.core.lookups.nextDueAt()
        }
}
