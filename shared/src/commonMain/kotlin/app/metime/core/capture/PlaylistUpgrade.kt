package app.metime.core.capture

import app.metime.core.library.LibraryConnection
import app.metime.core.library.model.DetailsLookup
import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.LookupPurpose
import app.metime.core.library.model.Validation
import app.metime.core.library.model.ValidationException
import app.metime.core.library.model.toDomain
import app.metime.core.library.model.toRow
import app.metime.core.logging.coreLog

/**
 * YouTube playlists saved before MeTime recognised them are links keyed by their address, so a new
 * share of the same playlist wouldn't find them (FR-011) and their details were never asked of
 * YouTube. Once, on the first start after the update, each becomes a playlist with the playlist
 * identity and its details are looked up again for the picture. One that would collide with an item
 * already holding that identity stays as it is: both stay, nothing is merged (invariant 6).
 */
internal class PlaylistUpgrade(
    private val library: LibraryConnection,
    private val now: () -> Long,
) {
    /** Upgrades the playlists if it hasn't been done; returns how many were upgraded. */
    fun runIfNeeded(): Int {
        val db = library.database
        if (db.libraryMetaQueries.getValue(DONE_KEY).executeAsOneOrNull() == DONE) return 0
        var upgraded = 0
        db.transaction {
            val playlists =
                db.contentItemQueries.youtubeLinks().executeAsList().mapNotNull { row ->
                    val recognition = SourceRecognizer.recognize(LinkNormalizer.normalize(row.url))
                    recognition.identityKey.takeIf { recognition.kind == ItemKind.Playlist }?.let { row.id to it }
                }
            for ((id, key) in playlists) {
                val taken = db.contentItemQueries.liveIdByIdentity(key).executeAsOneOrNull() != null
                if (taken || !valid(id, key)) continue
                val at = now()
                db.contentItemQueries.setKindAndIdentity(ItemKind.Playlist.raw, key, at, id)
                val lookup = DetailsLookup(id, LookupPurpose.Details, 0, at, null, at, at)
                db.detailsLookupQueries.insert(Validation.validate(lookup).toRow())
                upgraded++
            }
            db.libraryMetaQueries.setValue(DONE_KEY, DONE)
        }
        if (upgraded > 0) coreLog.i { "Playlist upgrade: $upgraded items are now playlists" }
        return upgraded
    }

    /** Every write is validated (invariant 4); one that fails a newer rule stays as it is. */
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
            Validation.validate(item.copy(kind = ItemKind.Playlist, identityKey = key))
            true
        } catch (e: ValidationException) {
            coreLog.w { "Playlist upgrade: an item failed validation (${e.field}); it stays a link" }
            false
        }
    }

    companion object {
        const val DONE_KEY = "playlist_upgrade"
        private const val DONE = "done"
    }
}
