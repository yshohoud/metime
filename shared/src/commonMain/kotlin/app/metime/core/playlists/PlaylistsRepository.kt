package app.metime.core.playlists

import app.metime.core.library.LibraryConnection
import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.Validation

/**
 * Playlist rows (data-model.md). Synchronous: callers run it on the library thread. Every change is
 * one transaction that keeps a playlist's positions dense 0..n−1 (playlist_entry.position) and
 * moves the playlist to the top of the list (playlist.updated_at).
 */
@Suppress("TooManyFunctions") // Every playlist row change, each one transaction, in one owner.
internal class PlaylistsRepository(
    private val connection: LibraryConnection,
    private val now: () -> Long,
) {
    private val db get() = connection.database
    private val queries get() = db.playlistQueries

    sealed interface AddOutcome

    data class Added(
        val name: String,
        val entryId: String,
    ) : AddOutcome

    data class AlreadyThere(
        val name: String,
    ) : AddOutcome

    data object Full : AddOutcome

    data object PlaylistGone : AddOutcome

    data object NotAddable : AddOutcome

    /** An entry as the play-through sees it. */
    data class QueueRow(
        val id: String,
        val position: Long,
        val target: PlaylistTarget,
        val isFinished: Boolean,
    )

    data class EntryRow(
        val id: String,
        val position: Long,
        val target: PlaylistTarget,
    )

    /** `(id, name)` of every live playlist, most recently changed first. */
    fun liveNames(): List<Pair<String, String>> = queries.liveNames().executeAsList().map { it.id to it.name }

    /** A live playlist's name, or null when it's deleted or gone. */
    fun liveName(playlistId: String): String? =
        queries
            .selectPlaylist(playlistId)
            .executeAsOneOrNull()
            ?.takeIf { it.deleted_at == null }
            ?.name

    /** A new, empty playlist named [name] (already checked by [PlaylistRules]). */
    fun create(name: String): String {
        val id = Validation.newId()
        queries.createPlaylist(id, name, now())
        return id
    }

    fun rename(
        playlistId: String,
        name: String,
    ): Boolean = queries.rename(name, now(), playlistId).value > 0

    fun softDelete(playlistId: String): Boolean = queries.softDelete(now(), playlistId).value > 0

    fun undelete(playlistId: String): Boolean = queries.undelete(playlistId).value > 0

    /** Removes playlists deleted more than a day ago, entries with them (research R4). */
    fun purge(): Int = queries.purgeDeleted(now() - PURGE_AFTER_MILLIS).value.toInt()

    fun summaries(
        playlistId: String?,
        picture: (String) -> String? = { it },
    ): List<PlaylistSummary> =
        queries.summaries(playlistId).executeAsList().map {
            PlaylistSummary(
                id = it.id,
                name = it.name,
                entryCount = it.entry_count.toInt(),
                totalSeconds = it.total_seconds.toLong().takeIf { _ -> it.unknown_lengths == 0L && it.entry_count > 0 },
                pictureAddress = it.picture?.let(picture),
                updatedAt = it.updated_at,
                hasResumePlace = it.resume_entry_id != null,
                allFinished = it.entry_count > 0 && it.unfinished == 0.0,
            )
        }

    /** The live playlists, with whether each holds [target] (FR-010). */
    fun choices(target: PlaylistTarget): List<PlaylistChoice> {
        val holding =
            when (target) {
                is PlaylistTarget.Item -> queries.playlistsWithItem(target.itemId).executeAsList()
                is PlaylistTarget.Episode -> queries.playlistsWithEpisode(target.episodeId).executeAsList()
            }.toSet()
        return liveNames().map { (id, name) -> PlaylistChoice(id, name, contains = id in holding) }
    }

    /** Adds [target] at the end (FR-011, FR-013), unless it's already there. */
    fun add(
        playlistId: String,
        target: PlaylistTarget,
    ): AddOutcome =
        db.transactionWithResult {
            val name = liveName(playlistId) ?: return@transactionWithResult PlaylistGone
            if (!isAddable(target)) return@transactionWithResult NotAddable
            if (entryFor(playlistId, target) != null) return@transactionWithResult AlreadyThere(name)
            if (!PlaylistRules.hasRoom(queries.entryCount(playlistId).executeAsOne())) return@transactionWithResult Full
            val id = Validation.newId()
            insert(id, playlistId, target, queries.nextPosition(playlistId).executeAsOne(), now())
            queries.touch(now(), playlistId)
            Added(name, id)
        }

    /** A live Library item that isn't a show, or an episode of a live show (FR-014). */
    fun isAddable(target: PlaylistTarget): Boolean =
        when (target) {
            is PlaylistTarget.Item -> {
                val item = db.contentItemQueries.selectById(target.itemId).executeAsOneOrNull()
                item != null && item.deleted_at == null && item.kind != ItemKind.Show.raw
            }
            is PlaylistTarget.Episode -> {
                val episode = db.feedEpisodeQueries.selectById(target.episodeId).executeAsOneOrNull()
                val show = episode?.let { db.contentItemQueries.selectById(it.show_id).executeAsOneOrNull() }
                show != null && show.deleted_at == null
            }
        }

    private fun entryFor(
        playlistId: String,
        target: PlaylistTarget,
    ): String? =
        when (target) {
            is PlaylistTarget.Item -> queries.findItemEntry(playlistId, target.itemId).executeAsOneOrNull()
            is PlaylistTarget.Episode -> queries.findEpisodeEntry(playlistId, target.episodeId).executeAsOneOrNull()
        }

    private fun insert(
        id: String,
        playlistId: String,
        target: PlaylistTarget,
        position: Long,
        addedAt: Long,
    ) {
        queries.insertEntryAt(
            id,
            playlistId,
            (target as? PlaylistTarget.Item)?.itemId,
            (target as? PlaylistTarget.Episode)?.episodeId,
            position,
            addedAt,
        )
    }

    /**
     * Moves [entryId] to the place of the visible entry now at [toIndex] (FR-030). Hidden entries
     * keep their stored places, so undoing a Library delete puts them back where they were.
     */
    fun move(
        playlistId: String,
        entryId: String,
        toIndex: Int,
    ): Boolean =
        db.transactionWithResult {
            if (liveName(playlistId) == null) return@transactionWithResult false
            val entry =
                queries.selectEntry(entryId, playlistId).executeAsOneOrNull() ?: return@transactionWithResult false
            val visible = queue(playlistId)
            if (visible.isEmpty()) return@transactionWithResult false
            val to = visible[toIndex.coerceIn(0, visible.lastIndex)].position
            val from = entry.position
            if (to != from) {
                if (to >
                    from
                ) {
                    queries.shiftRange(-1, playlistId, from + 1, to)
                } else {
                    queries.shiftRange(
                        1,
                        playlistId,
                        to,
                        from - 1,
                    )
                }
                queries.setPosition(to, entryId)
                queries.touch(now(), playlistId)
            }
            true
        }

    /** Removes [entryId]; its item or episode stays in the Library (FR-031, SC-006). */
    fun remove(
        playlistId: String,
        entryId: String,
    ): RemovedEntry? =
        db.transactionWithResult {
            if (liveName(playlistId) == null) return@transactionWithResult null
            val entry =
                queries.selectEntry(entryId, playlistId).executeAsOneOrNull() ?: return@transactionWithResult null
            queries.deleteEntry(entryId)
            queries.shiftRange(-1, playlistId, entry.position + 1, Long.MAX_VALUE)
            queries.touch(now(), playlistId)
            val target =
                entry.item_id?.let { PlaylistTarget.Item(it) } ?: PlaylistTarget.Episode(checkNotNull(entry.episode_id))
            RemovedEntry(entry.id, playlistId, target, entry.position, entry.added_at)
        }

    /**
     * Puts a removed entry back at its place (FR-031). False when its playlist or its target is
     * gone; true (with nothing added) when the target was added again meanwhile.
     */
    fun undoRemove(token: RemovedEntry): Boolean =
        db.transactionWithResult {
            if (liveName(token.playlistId) == null || !targetExists(token.target)) return@transactionWithResult false
            if (entryFor(token.playlistId, token.target) != null) return@transactionWithResult true
            val position = minOf(token.position, queries.nextPosition(token.playlistId).executeAsOne())
            queries.shiftRange(1, token.playlistId, position, Long.MAX_VALUE)
            val idFree = db.playlistQueries.selectEntry(token.entryId, token.playlistId).executeAsOneOrNull() == null
            insert(
                if (idFree) token.entryId else Validation.newId(),
                token.playlistId,
                token.target,
                position,
                token.addedAt,
            )
            queries.touch(now(), token.playlistId)
            true
        }

    /** The row still exists (live or deleted: a deleted item's entry is kept hidden). */
    private fun targetExists(target: PlaylistTarget): Boolean =
        when (target) {
            is PlaylistTarget.Item -> db.contentItemQueries.selectById(target.itemId).executeAsOneOrNull() != null
            is PlaylistTarget.Episode -> db.feedEpisodeQueries.selectById(target.episodeId).executeAsOneOrNull() != null
        }

    /** Every visible entry in order, for the play-through and moves. */
    fun queue(playlistId: String): List<QueueRow> =
        queries.queueEntries(playlistId).executeAsList().map {
            QueueRow(it.id, it.position, target(it.item_id, it.episode_id), it.state == FINISHED)
        }

    /** A page of visible entries after the stored position [after] (keyset, research R11). */
    fun page(
        playlistId: String,
        after: Long,
        limit: Int,
    ): List<EntryRow> =
        queries.entriesPage(playlistId, after, limit.toLong()).executeAsList().map {
            EntryRow(it.id, it.position, target(it.item_id, it.episode_id))
        }

    /** Where the last play-through stopped (data-model.md playlist.resume_entry_id, playlist.play_from_start). */
    fun resumePlace(playlistId: String): Pair<String?, Boolean>? =
        queries.selectPlaylist(playlistId).executeAsOneOrNull()?.takeIf { it.deleted_at == null }?.let {
            it.resume_entry_id to (it.play_from_start != 0L)
        }

    fun setResumePlace(
        playlistId: String,
        entryId: String?,
        fromStart: Boolean,
    ) {
        queries.setResume(entryId, if (fromStart) 1L else 0L, playlistId)
    }

    private fun target(
        itemId: String?,
        episodeId: String?,
    ): PlaylistTarget = itemId?.let { PlaylistTarget.Item(it) } ?: PlaylistTarget.Episode(checkNotNull(episodeId))

    companion object {
        const val PURGE_AFTER_MILLIS = 24L * 60 * 60 * 1000
        private const val FINISHED = "finished"
    }
}
