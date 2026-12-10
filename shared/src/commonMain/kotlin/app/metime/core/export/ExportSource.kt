package app.metime.core.export

import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.Validation
import app.metime.db.LibraryDatabase
import kotlinx.serialization.json.JsonElement

/** Where an export reads from: the open library, or a damaged or unmigrated copy (salvage). */
internal interface ExportSource {
    val schemaVersion: Long
    val itemCount: Int

    /** Rows that couldn't be read or that the format can't hold (salvage only). */
    val skipped: Int get() = 0

    /** Items in pages, each with its notes. */
    fun itemPages(): Sequence<List<ItemDto>>

    fun playlists(): List<PlaylistDto>

    fun eventPages(): Sequence<List<EventDto>>

    /** Deleted items' history (feature 003 FR-036); none for a salvage. */
    fun deletedItemPages(): Sequence<List<DeletedItemDto>> = emptySequence()

    fun settings(): Map<String, JsonElement>
}

/** The open library, read page by page so memory stays flat (SC-006). */
internal class DatabaseSource(
    private val db: LibraryDatabase,
    override val schemaVersion: Long,
    private val pageSize: Long = PAGE_SIZE,
) : ExportSource {
    override val itemCount: Int =
        db.contentItemQueries
            .countLive()
            .executeAsOne()
            .toInt()

    override fun itemPages(): Sequence<List<ItemDto>> =
        pages { after ->
            val rows = db.contentItemQueries.exportPage(after, pageSize).executeAsList()
            val notes =
                if (rows.isEmpty()) {
                    emptyMap()
                } else {
                    db.noteQueries
                        .listForItems(rows.map { it.id })
                        .executeAsList()
                        .groupBy(
                            { it.item_id },
                        ) { NoteDto(it.id, it.body, isoTime(it.created_at), isoTime(it.updated_at)) }
                }
            rows.map { row ->
                ItemDto(
                    id = row.id,
                    kind = row.kind,
                    source = row.source,
                    url = row.url,
                    title = row.title,
                    // Only web addresses: a local image reference would reveal a file (FR-020, T149).
                    thumbnailUrl = row.thumbnail_url?.takeIf(Validation::isAllowedUrl),
                    durationSeconds = row.duration_seconds,
                    state = row.state,
                    progressSeconds = row.progress_seconds,
                    availability = row.availability,
                    savedAt = isoTime(row.saved_at),
                    createdAt = isoTime(row.created_at),
                    updatedAt = isoTime(row.updated_at),
                    metadata = metadataObject(row.metadata),
                    notes = notes[row.id].orEmpty(),
                    sharedText = row.shared_text,
                    sharedFromApp = row.shared_from_app,
                    sharedFromBasis = row.shared_from_basis,
                    visibility = row.visibility,
                    embeddable = row.embeddable?.let { it != 0L },
                    show = if (row.kind == ItemKind.Show.raw) ExportShows.show(db, row.id) else null,
                    episodes = if (row.kind == ItemKind.Show.raw) ExportShows.episodes(db, row.id) else null,
                )
            } to rows.lastOrNull()?.id
        }

    override fun playlists(): List<PlaylistDto> =
        db.playlistQueries.listPlaylists().executeAsList().map { p ->
            val entries =
                db.playlistQueries.listTargets(p.id).executeAsList().mapNotNull { row ->
                    when {
                        row.item_id != null -> PlaylistEntryDto(itemId = row.item_id)
                        row.episode_id != null -> PlaylistEntryDto(episodeId = row.episode_id)
                        else -> null
                    }
                }
            PlaylistDto(
                id = p.id,
                name = p.name,
                sortIndex = p.sort_index,
                createdAt = isoTime(p.created_at),
                updatedAt = isoTime(p.updated_at),
                itemIds = entries.mapNotNull { it.itemId }.distinct(),
                entries = entries,
            )
        }

    override fun eventPages(): Sequence<List<EventDto>> =
        pages { after ->
            val rows = db.engagementEventQueries.exportPage(after, pageSize).executeAsList()
            rows.map {
                EventDto(
                    it.id,
                    it.item_id,
                    it.type,
                    isoTime(it.occurred_at),
                    it.duration_seconds,
                    it.is_estimated != 0L,
                    it.episode_id,
                )
            } to rows.lastOrNull()?.id
        }

    override fun deletedItemPages(): Sequence<List<DeletedItemDto>> =
        pages { after ->
            val rows = db.contentItemQueries.exportDeletedPage(after, pageSize).executeAsList()
            rows.map { row ->
                val events =
                    db.engagementEventQueries.listByItem(row.id).executeAsList().map {
                        EventDto(
                            it.id,
                            it.item_id,
                            it.type,
                            isoTime(it.occurred_at),
                            it.duration_seconds,
                            it.is_estimated != 0L,
                        )
                    }
                DeletedItemDto(
                    id = row.id,
                    kind = row.kind,
                    source = row.source,
                    durationSeconds = row.duration_seconds,
                    deletedAt = isoTime(row.deleted_at),
                    events = events,
                )
            } to rows.lastOrNull()?.id
        }

    override fun settings(): Map<String, JsonElement> =
        db.settingQueries
            .listAll()
            .executeAsList()
            .associate { it.key to settingValue(it.value_) }

    /** Keyset paging: each page starts after the last ID of the one before. */
    private fun <T> pages(next: (after: String) -> Pair<List<T>, String?>): Sequence<List<T>> =
        sequence {
            var after: String? = ""
            while (after != null) {
                val (page, last) = next(after)
                if (page.isNotEmpty()) yield(page)
                after = if (page.isEmpty()) null else last
            }
        }

    private companion object {
        const val PAGE_SIZE = 500L
    }
}
