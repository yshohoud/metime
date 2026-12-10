package app.metime.core.lookup

import app.metime.core.library.LibraryConnection
import app.metime.core.logging.coreLog

/**
 * Facebook items saved before MeTime recorded whether they're public and whether Facebook's player
 * shows them (`content_item.visibility`, `embeddable`, schema v5) are looked up again, once, on the
 * first start after the update. One whose details lookup is already queued keeps it.
 */
internal class FacebookAccessRequeue(
    private val library: LibraryConnection,
    private val now: () -> Long,
) {
    /** Queues the lookups if it hasn't been done; returns how many were queued. */
    fun runIfNeeded(): Int {
        val db = library.database
        if (db.libraryMetaQueries.getValue(FACEBOOK_ACCESS_DONE_KEY).executeAsOneOrNull() == FACEBOOK_ACCESS_DONE) {
            return 0
        }
        val queued =
            db.transactionWithResult {
                val ids = db.contentItemQueries.facebookWithoutAccess().executeAsList()
                LookupQueue.queueDetails(library, ids, now).also {
                    db.libraryMetaQueries.setValue(FACEBOOK_ACCESS_DONE_KEY, FACEBOOK_ACCESS_DONE)
                }
            }
        if (queued > 0) coreLog.i { "Facebook access: $queued items are looked up again" }
        return queued
    }

    companion object {
        const val FACEBOOK_ACCESS_DONE_KEY = "facebook_access_requeue"
        private const val FACEBOOK_ACCESS_DONE = "done"
    }
}
