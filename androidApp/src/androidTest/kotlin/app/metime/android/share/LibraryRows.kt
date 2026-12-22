package app.metime.android.share

import app.metime.android.shell.AppExport
import app.metime.android.shell.TestApp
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

    /** When the app's next details lookup is due, as its lookup worker sees it; null when none is waiting. */
    fun nextLookupDueAt(): Long? =
        runBlocking {
            val session = TestApp.app.session.value
            session.awaitStarted()
            session.core.lookups.nextDueAt()
        }
}
