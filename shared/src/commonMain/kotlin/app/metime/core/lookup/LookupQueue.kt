package app.metime.core.lookup

import app.metime.core.library.LibraryConnection
import app.metime.core.library.model.DetailsLookup
import app.metime.core.library.model.LookupPurpose
import app.metime.core.library.model.Validation
import app.metime.core.library.model.toRow

/** Queuing details lookups again, for the one-time requeues (FacebookTitleRequeue, FacebookAccessRequeue). */
internal object LookupQueue {
    /**
     * Queues a details lookup for each of [ids] that hasn't one waiting already; returns how many.
     * Run inside a transaction.
     */
    fun queueDetails(
        library: LibraryConnection,
        ids: List<String>,
        now: () -> Long,
    ): Int {
        val db = library.database
        var queued = 0
        for (id in ids) {
            val waiting = db.detailsLookupQueries.forItem(id).executeAsList()
            if (waiting.any { it.purpose == LookupPurpose.Details.raw }) continue
            val at = now()
            val lookup = DetailsLookup(id, LookupPurpose.Details, 0, at, null, at, at)
            db.detailsLookupQueries.insert(Validation.validate(lookup).toRow())
            queued++
        }
        return queued
    }
}
