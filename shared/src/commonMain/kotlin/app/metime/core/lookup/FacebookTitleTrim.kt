package app.metime.core.lookup

import app.metime.core.library.LibraryConnection
import app.metime.core.library.model.Validation
import app.metime.core.library.model.toDomain
import app.metime.core.logging.coreLog

/**
 * Facebook items named before MeTime dropped the counts Facebook puts before a reel's or video's
 * title ("48K views · 91K reactions | …", [FacebookPage.withoutLead]) lose them, once, on the first
 * start after the update. Only the title changes; nothing is fetched.
 */
internal class FacebookTitleTrim(
    private val library: LibraryConnection,
    private val now: () -> Long,
) {
    /** Trims the titles if it hasn't been done; returns how many changed. */
    fun runIfNeeded(): Int {
        val db = library.database
        if (db.libraryMetaQueries.getValue(FACEBOOK_TRIM_DONE_KEY).executeAsOneOrNull() == FACEBOOK_TRIM_DONE) {
            return 0
        }
        val trimmed =
            db.transactionWithResult {
                val items =
                    db.contentItemQueries
                        .facebookTitles()
                        .executeAsList()
                        .filter { FacebookPage.withoutLead(it.title) != it.title }
                        .mapNotNull {
                            db.contentItemQueries
                                .selectById(it.id)
                                .executeAsOneOrNull()
                                ?.toDomain()
                        }
                for (item in items) {
                    // Every write is validated (invariant 4).
                    val valid =
                        Validation.validate(
                            item.copy(title = FacebookPage.withoutLead(item.title), updatedAt = now()),
                        )
                    db.contentItemQueries.setTitle(valid.title, valid.updatedAt, valid.id)
                }
                val changed = items.size
                db.libraryMetaQueries.setValue(FACEBOOK_TRIM_DONE_KEY, FACEBOOK_TRIM_DONE)
                changed
            }
        if (trimmed > 0) coreLog.i { "Facebook titles: $trimmed trimmed" }
        return trimmed
    }

    companion object {
        const val FACEBOOK_TRIM_DONE_KEY = "facebook_title_trim"
        private const val FACEBOOK_TRIM_DONE = "done"
    }
}
