package app.metime.core.lookup

import app.metime.core.capture.ShareParser
import app.metime.core.library.LibraryConnection
import app.metime.core.library.model.DetailsLookup
import app.metime.core.library.model.LookupPurpose
import app.metime.core.library.model.Validation
import app.metime.core.library.model.toRow
import app.metime.core.logging.coreLog

/**
 * Facebook posts saved before MeTime read their own pages ([FacebookPage]) are named only by their
 * link (`ShareParser.readable`). Once, on the first start after the update, each one still named by
 * its link is looked up again. One whose details lookup is already queued keeps it.
 */
internal class FacebookTitleRequeue(
    private val library: LibraryConnection,
    private val now: () -> Long,
) {
    /** Queues the lookups if it hasn't been done; returns how many were queued. */
    fun runIfNeeded(): Int {
        val db = library.database
        if (db.libraryMetaQueries.getValue(FACEBOOK_REQUEUE_DONE_KEY).executeAsOneOrNull() ==
            FACEBOOK_REQUEUE_DONE
        ) {
            return 0
        }
        var queued = 0
        db.transaction {
            val untitled =
                db.contentItemQueries.facebookTitles().executeAsList().filter { row ->
                    row.url?.let { row.title == ShareParser.readable(it) } == true
                }
            for (id in untitled.map { it.id }) {
                val waiting = db.detailsLookupQueries.forItem(id).executeAsList()
                if (waiting.any { it.purpose == LookupPurpose.Details.raw }) continue
                val at = now()
                val lookup = DetailsLookup(id, LookupPurpose.Details, 0, at, null, at, at)
                db.detailsLookupQueries.insert(Validation.validate(lookup).toRow())
                queued++
            }
            db.libraryMetaQueries.setValue(FACEBOOK_REQUEUE_DONE_KEY, FACEBOOK_REQUEUE_DONE)
        }
        if (queued > 0) coreLog.i { "Facebook titles: $queued posts are looked up again" }
        return queued
    }

    companion object {
        const val FACEBOOK_REQUEUE_DONE_KEY = "facebook_title_requeue"
        private const val FACEBOOK_REQUEUE_DONE = "done"
    }
}
