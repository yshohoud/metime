package app.metime.core.capture

import app.metime.core.library.LibraryConnection
import app.metime.core.library.model.Validation
import app.metime.core.library.model.ValidationException
import app.metime.core.library.model.toDomain
import app.metime.core.logging.coreLog

/**
 * The first start after the upgrade to schema 2 (research.md R9, T090): the migration gave each
 * existing item its own link as its identity; this gives it the identity the recognizer gives it
 * now, so a later share of the same thing in another form finds it (FR-011). Runs once, in
 * batches, oldest items first. Where two items would get the same identity the later one keeps its
 * plain link: both stay, nothing is merged or lost, and the count is logged (invariant 6).
 */
internal class IdentityBackfill(
    private val library: LibraryConnection,
) {
    /** Refines the identities if it hasn't been done; returns how many items kept their plain key. */
    fun runIfNeeded(): Int {
        val db = library.database
        if (db.libraryMetaQueries.getValue(DONE_KEY).executeAsOneOrNull() == DONE) return 0
        var offset = 0L
        var collisions = 0
        while (true) {
            val page =
                db.contentItemQueries
                    .identityBackfillPage(BATCH_SIZE.toLong(), offset)
                    .executeAsList()
            if (page.isEmpty()) break
            val changes =
                page.mapNotNull { row ->
                    val key = SourceRecognizer.recognize(LinkNormalizer.normalize(row.url)).identityKey
                    // Only items whose identity is still their own link: one learned from a lookup is
                    // kept (a repair makes this run again; T108 review).
                    key
                        .takeIf { it != row.identity_key && (row.identity_key == null || row.identity_key == row.url) }
                        ?.let { row.id to it }
                }
            db.transaction {
                for ((id, key) in changes) {
                    if (db.contentItemQueries.liveIdByIdentity(key).executeAsOneOrNull() != null || !valid(id, key)) {
                        collisions++
                    } else {
                        db.contentItemQueries.setIdentityKey(key, id)
                    }
                }
            }
            offset += page.size
        }
        db.libraryMetaQueries.setValue(DONE_KEY, DONE)
        if (collisions > 0) coreLog.i { "Identity backfill: $collisions items kept their link as their identity" }
        return collisions
    }

    /**
     * Every write is validated (invariant 4). An older item that fails a newer rule elsewhere keeps
     * its plain key rather than stop the library opening.
     */
    private fun valid(
        id: String,
        key: String,
    ): Boolean {
        val item =
            library.database.contentItemQueries
                .selectById(id)
                .executeAsOneOrNull()
                ?.toDomain() ?: return false
        return try {
            Validation.validate(item.copy(identityKey = key))
            true
        } catch (e: ValidationException) {
            coreLog.w { "Identity backfill: an item failed validation (${e.field}); it keeps its link as its identity" }
            false
        }
    }

    companion object {
        const val DONE_KEY = "identity_backfill"
        private const val DONE = "done"
        const val BATCH_SIZE = 500
    }
}
