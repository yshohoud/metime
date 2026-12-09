package app.metime.core.playlists

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToOne
import app.metime.core.capture.CaptureFailure
import app.metime.core.feed.FeedItemMapper
import app.metime.core.feed.storageWrite
import app.metime.core.library.LibraryConnection
import app.metime.core.library.model.ItemState
import app.metime.core.library.model.toDomain
import app.metime.core.logging.coreLog
import app.metime.core.platform.PlatformServices
import app.metime.core.shows.Episode
import app.metime.core.shows.MediaKind
import app.metime.db.EpisodesByIds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * Making and changing playlists (contracts/playlists-api.md `Playlists`, feature 006). Every rule is
 * here; the apps show results. Writes run on the library thread and return typed results; a full
 * disk or a damaged library is a `Failed`, never a crash (Constitution XI). Names are never logged.
 */
@Suppress("TooManyFunctions") // The contract's Playlists API, in one owner.
class Playlists internal constructor(
    private val platform: PlatformServices,
    private val dispatcher: CoroutineDispatcher,
    private val connection: () -> LibraryConnection?,
    private val mapper: () -> FeedItemMapper,
    private val classifier: () -> EntryClassifier?,
    private val playback: PlaylistPlayback,
) {
    private fun now(): Long = platform.clock.now().toEpochMilliseconds()

    private fun repository(): PlaylistsRepository? = connection()?.let { PlaylistsRepository(it, ::now) }

    private fun isCorruption(e: Throwable) = platform.databaseDrivers.isCorruption(e)

    private fun picture(raw: String): String? = mapper().pictureAddress(raw)

    /** Live playlists, most recently changed first (FR-002); emits again on any change. */
    fun list(): Flow<List<PlaylistSummary>> {
        val db = connection()?.database ?: return emptyFlow()
        return db.playlistQueries.summaries(null).asFlow().map {
            withContext(dispatcher) { repository()?.summaries(null, ::picture).orEmpty() }
        }
    }

    /** One playlist; null once it's deleted. */
    fun get(playlistId: String): Flow<PlaylistSummary?> {
        val db = connection()?.database ?: return emptyFlow()
        return db.playlistQueries.summaries(playlistId).asFlow().map {
            withContext(dispatcher) { repository()?.summaries(playlistId, ::picture)?.singleOrNull() }
        }
    }

    /** Emits whenever the playlist's entries or what they show change, so its screen reads them again. */
    fun entriesFlow(playlistId: String): Flow<Unit> {
        val db = connection()?.database ?: return emptyFlow()
        return db.playlistQueries
            .changeProbe(playlistId)
            .asFlow()
            .mapToOne(dispatcher)
            .distinctUntilChanged()
            .map { }
    }

    /** A page of visible entries in order, after the stored position [after] (null for the first page). */
    @Throws(Exception::class)
    suspend fun entries(
        playlistId: String,
        after: Long? = null,
        limit: Int = PAGE,
    ): PlaylistEntryPage =
        withContext(dispatcher) {
            val conn = connection() ?: return@withContext PlaylistEntryPage(emptyList(), null)
            val repo = PlaylistsRepository(conn, ::now)
            val size = limit.coerceIn(1, PAGE)
            val rows = repo.page(playlistId, after ?: -1, size + 1)
            val page = rows.take(size)
            PlaylistEntryPage(entryInfos(conn, page), if (rows.size > size) page.last().position else null)
        }

    private fun entryInfos(
        conn: LibraryConnection,
        rows: List<PlaylistsRepository.EntryRow>,
    ): List<PlaylistEntryInfo> {
        val targets = targets(conn, rows, classifier())
        return rows.mapNotNull { row ->
            val (target, playsAs) = targets[row.id] ?: return@mapNotNull null
            val finished =
                when (target) {
                    is EntryTarget.Item -> target.item.state == ItemState.Finished
                    is EntryTarget.Episode -> target.episode.state == ItemState.Finished
                }
            PlaylistEntryInfo(
                id = row.id,
                position = row.position,
                target = target,
                isFinished = finished,
                playsAs = playsAs,
            )
        }
    }

    /** What each entry shows and how it plays, read for the whole page at once (no query per entry). */
    private fun targets(
        conn: LibraryConnection,
        rows: List<PlaylistsRepository.EntryRow>,
        classify: EntryClassifier?,
    ): Map<String, Pair<EntryTarget, PlaysAs>> {
        val db = conn.database
        val itemIds = rows.mapNotNull { (it.target as? PlaylistTarget.Item)?.itemId }
        val episodeIds = rows.mapNotNull { (it.target as? PlaylistTarget.Episode)?.episodeId }
        val items =
            itemIds
                .ifEmpty { null }
                ?.let { ids ->
                    db.contentItemQueries.selectByIds(ids).executeAsList()
                }.orEmpty()
        val withNotes =
            itemIds
                .ifEmpty { null }
                ?.let { ids ->
                    db.noteQueries.listForItems(ids).executeAsList()
                }.orEmpty()
        val episodes =
            episodeIds
                .ifEmpty { null }
                ?.let { ids ->
                    db.playlistQueries.episodesByIds(ids).executeAsList()
                }.orEmpty()
        val itemsById = items.associate { it.id to it.toDomain() }
        val notes = withNotes.mapTo(HashSet()) { it.item_id }
        val episodesById = episodes.associateBy { it.id }
        val now = now()
        val mapper = mapper()
        return rows
            .mapNotNull { row ->
                val target =
                    when (val t = row.target) {
                        is PlaylistTarget.Item ->
                            itemsById[t.itemId]?.let {
                                EntryTarget.Item(mapper.map(it, it.id in notes, now)) to
                                    (classify?.item(it) ?: PlaysAs.OPEN_AND_WAIT)
                            }
                        is PlaylistTarget.Episode ->
                            episodesById[t.episodeId]?.let {
                                val plays =
                                    classify?.episode(
                                        hasMedia = it.has_media,
                                        media = MediaKind.from(it.media_type),
                                        blog = it.show_type == app.metime.core.shows.ShowType.BLOG.raw,
                                        hasText = it.has_content || it.web_url != null,
                                    ) ?: PlaysAs.OPEN_AND_WAIT
                                episodeTarget(it, mapper) to plays
                            }
                    }
                target?.let { row.id to it }
            }.toMap()
    }

    private fun episodeTarget(
        row: EpisodesByIds,
        mapper: FeedItemMapper,
    ): EntryTarget.Episode =
        EntryTarget.Episode(
            Episode(
                id = row.id,
                showId = row.show_id,
                title = row.title,
                summary = row.summary,
                publishedAt = row.published_at,
                durationSeconds = row.duration_seconds,
                media = MediaKind.from(row.media_type),
                webUrl = row.web_url,
                artworkUrl = row.artwork_url,
                state = ItemState.from(row.state),
                progressSeconds = row.progress_seconds,
                isNew = row.is_new == 1L,
                inFeed = row.in_feed == 1L,
                contentIsFull = row.content_is_full == 1L,
                hasContent = row.has_content,
            ),
            showTitle = row.show_title,
            pictureAddress = (row.artwork_url ?: row.show_picture)?.let(mapper::pictureAddress),
        )

    /** A new, empty playlist (FR-001). */
    @Throws(Exception::class)
    suspend fun create(name: String): PlaylistCreateResult = createWith(name, target = null)

    /** "New playlist" in the add sheet: creates it with [target] in it, or nothing at all. */
    @Throws(Exception::class)
    suspend fun createAndAdd(
        name: String,
        target: PlaylistTarget,
    ): PlaylistCreateResult = createWith(name, target)

    private suspend fun createWith(
        name: String,
        target: PlaylistTarget?,
    ): PlaylistCreateResult =
        withContext(dispatcher) {
            val conn = connection() ?: return@withContext PlaylistCreateResult.Failed(CaptureFailure.STORAGE_ERROR)
            val repo = PlaylistsRepository(conn, ::now)
            val result =
                storageWrite<PlaylistCreateResult>(::isCorruption, { PlaylistCreateResult.Failed(it) }) {
                    conn.database.transactionWithResult {
                        when (val checked = PlaylistRules.checkName(name, repo.liveNames())) {
                            PlaylistRules.Name.Empty -> PlaylistCreateResult.NameEmpty
                            PlaylistRules.Name.TooLong -> PlaylistCreateResult.NameTooLong
                            PlaylistRules.Name.Taken -> PlaylistCreateResult.NameTaken
                            is PlaylistRules.Name.Ok ->
                                if (target != null && !repo.isAddable(target)) {
                                    PlaylistCreateResult.NotAddable
                                } else {
                                    val id = repo.create(checked.trimmed)
                                    target?.let { repo.add(id, it) }
                                    PlaylistCreateResult.Created(id, checked.trimmed)
                                }
                        }
                    }
                }
            coreLog.i { "Playlist create: $result" }
            result
        }

    /** FR-003. */
    @Throws(Exception::class)
    suspend fun rename(
        playlistId: String,
        name: String,
    ): PlaylistRenameResult =
        withContext(dispatcher) {
            val conn = connection() ?: return@withContext PlaylistRenameResult.Failed(CaptureFailure.STORAGE_ERROR)
            val repo = PlaylistsRepository(conn, ::now)
            storageWrite<PlaylistRenameResult>(::isCorruption, { PlaylistRenameResult.Failed(it) }) {
                conn.database.transactionWithResult {
                    if (repo.liveName(playlistId) == null) return@transactionWithResult PlaylistRenameResult.NotFound
                    when (val checked = PlaylistRules.checkName(name, repo.liveNames(), renaming = playlistId)) {
                        PlaylistRules.Name.Empty -> PlaylistRenameResult.NameEmpty
                        PlaylistRules.Name.TooLong -> PlaylistRenameResult.NameTooLong
                        PlaylistRules.Name.Taken -> PlaylistRenameResult.NameTaken
                        is PlaylistRules.Name.Ok ->
                            if (repo.rename(
                                    playlistId,
                                    checked.trimmed,
                                )
                            ) {
                                PlaylistRenameResult.Renamed
                            } else {
                                PlaylistRenameResult.NotFound
                            }
                    }
                }
            }
        }

    /** Deletes the playlist, never its items (FR-003, SC-006); Undo is offered. A live play-through of it stops. */
    @Throws(Exception::class)
    suspend fun delete(playlistId: String): PlaylistDeleteResult =
        withContext(dispatcher) {
            val repo = repository() ?: return@withContext PlaylistDeleteResult.Failed(CaptureFailure.STORAGE_ERROR)
            storageWrite<PlaylistDeleteResult>(::isCorruption, { PlaylistDeleteResult.Failed(it) }) {
                if (repo.softDelete(playlistId)) {
                    playback.playlistDeleted(playlistId)
                    PlaylistDeleteResult.Deleted
                } else {
                    PlaylistDeleteResult.NotFound
                }
            }.also { coreLog.i { "Playlist delete: $it" } }
        }

    @Throws(Exception::class)
    suspend fun undoDelete(playlistId: String): PlaylistUndoResult =
        withContext(dispatcher) {
            val repo = repository() ?: return@withContext PlaylistUndoResult.Failed(CaptureFailure.STORAGE_ERROR)
            storageWrite<PlaylistUndoResult>(::isCorruption, { PlaylistUndoResult.Failed(it) }) {
                when (repo.undelete(playlistId)) {
                    PlaylistsRepository.UndoOutcome.RESTORED -> PlaylistUndoResult.Restored
                    PlaylistsRepository.UndoOutcome.NAME_TAKEN -> PlaylistUndoResult.NameTaken
                    PlaylistsRepository.UndoOutcome.FULL -> PlaylistUndoResult.Full
                    PlaylistsRepository.UndoOutcome.GONE -> PlaylistUndoResult.NotFound
                }
            }
        }

    /** The live playlists for the add sheet, marking those that hold [target] (FR-010). */
    @Throws(Exception::class)
    suspend fun choices(target: PlaylistTarget): List<PlaylistChoice> =
        withContext(dispatcher) { repository()?.choices(target).orEmpty() }

    /** Adds [target] at the end (FR-011, FR-013). */
    @Throws(Exception::class)
    suspend fun add(
        playlistId: String,
        target: PlaylistTarget,
    ): PlaylistAddResult =
        withContext(dispatcher) {
            val repo = repository() ?: return@withContext PlaylistAddResult.Failed(CaptureFailure.STORAGE_ERROR)
            storageWrite<PlaylistAddResult>(::isCorruption, { PlaylistAddResult.Failed(it) }) {
                when (val outcome = repo.add(playlistId, target)) {
                    is PlaylistsRepository.Added -> PlaylistAddResult.Added(outcome.name)
                    is PlaylistsRepository.AlreadyThere -> PlaylistAddResult.AlreadyThere(outcome.name)
                    PlaylistsRepository.Full -> PlaylistAddResult.Full(PlaylistRules.PLAYLIST_ENTRY_LIMIT)
                    PlaylistsRepository.PlaylistGone -> PlaylistAddResult.NotFound
                    PlaylistsRepository.NotAddable -> PlaylistAddResult.NotAddable
                }
            }.also { coreLog.i { "Playlist add: $it" } }
        }

    /** Moves an entry to the place of the visible entry at [toIndex] (FR-030). */
    @Throws(Exception::class)
    suspend fun move(
        playlistId: String,
        entryId: String,
        toIndex: Int,
    ): PlaylistMoveResult =
        withContext(dispatcher) {
            val repo = repository() ?: return@withContext PlaylistMoveResult.Failed(CaptureFailure.STORAGE_ERROR)
            storageWrite<PlaylistMoveResult>(::isCorruption, { PlaylistMoveResult.Failed(it) }) {
                if (repo.move(playlistId, entryId, toIndex)) PlaylistMoveResult.Moved else PlaylistMoveResult.NotFound
            }
        }

    /** Removes an entry; its item stays in the Library (FR-031). Keep the token for Undo. */
    @Throws(Exception::class)
    suspend fun remove(
        playlistId: String,
        entryId: String,
    ): PlaylistRemoveResult =
        withContext(dispatcher) {
            val repo = repository() ?: return@withContext PlaylistRemoveResult.Failed(CaptureFailure.STORAGE_ERROR)
            storageWrite<PlaylistRemoveResult>(::isCorruption, { PlaylistRemoveResult.Failed(it) }) {
                repo.remove(playlistId, entryId)?.let { PlaylistRemoveResult.Removed(it) }
                    ?: PlaylistRemoveResult.NotFound
            }
        }

    @Throws(Exception::class)
    suspend fun undoRemove(token: RemovedEntry): PlaylistUndoResult =
        withContext(dispatcher) {
            val repo = repository() ?: return@withContext PlaylistUndoResult.Failed(CaptureFailure.STORAGE_ERROR)
            storageWrite<PlaylistUndoResult>(::isCorruption, { PlaylistUndoResult.Failed(it) }) {
                when (repo.undoRemove(token)) {
                    PlaylistsRepository.UndoOutcome.RESTORED -> PlaylistUndoResult.Restored
                    PlaylistsRepository.UndoOutcome.NAME_TAKEN -> PlaylistUndoResult.NameTaken
                    PlaylistsRepository.UndoOutcome.FULL -> PlaylistUndoResult.Full
                    PlaylistsRepository.UndoOutcome.GONE -> PlaylistUndoResult.NotFound
                }
            }
        }

    /** At start-up: playlists deleted more than a day ago go, with their entries (research R4). */
    internal fun purgeDeleted(conn: LibraryConnection): Int = PlaylistsRepository(conn, ::now).purge()

    companion object {
        const val PAGE = 100
    }
}
