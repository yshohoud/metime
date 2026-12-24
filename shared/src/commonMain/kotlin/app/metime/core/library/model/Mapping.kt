package app.metime.core.library.model

import app.metime.db.Content_item
import app.metime.db.Engagement_event
import app.metime.db.Playlist_entry
import app.metime.db.Note as NoteRow
import app.metime.db.Playlist as PlaylistRow

/** Conversions between generated SQLDelight rows and the domain model. */
fun Content_item.toDomain(): ContentItem =
    ContentItem(
        id = id,
        kind = ItemKind.from(kind),
        source = source,
        url = url,
        localRef = local_ref,
        title = title,
        thumbnailUrl = thumbnail_url,
        durationSeconds = duration_seconds,
        state = ItemState.from(state),
        progressSeconds = progress_seconds,
        availability = Availability.from(availability),
        enrichmentStatus = EnrichmentStatus.from(enrichment_status),
        metadata = metadata,
        savedAt = saved_at,
        createdAt = created_at,
        updatedAt = updated_at,
        deletedAt = deleted_at,
        identityKey = identity_key,
        sharedText = shared_text,
        sharedFromApp = shared_from_app,
        sharedFromBasis = shared_from_basis?.let(SharingBasis::from),
        visibility = visibility?.let(Visibility::from),
        embeddable = embeddable?.let { it != 0L },
    )

fun ContentItem.toRow(): Content_item =
    Content_item(
        id = id,
        kind = kind.raw,
        source = source,
        url = url,
        local_ref = localRef,
        title = title,
        thumbnail_url = thumbnailUrl,
        duration_seconds = durationSeconds,
        state = state.raw,
        progress_seconds = progressSeconds,
        availability = availability.raw,
        enrichment_status = enrichmentStatus.raw,
        metadata = metadata,
        saved_at = savedAt,
        created_at = createdAt,
        updated_at = updatedAt,
        deleted_at = deletedAt,
        identity_key = identityKey,
        shared_text = sharedText,
        shared_from_app = sharedFromApp,
        shared_from_basis = sharedFromBasis?.raw,
        visibility = visibility?.raw,
        embeddable = embeddable?.let { if (it) 1L else 0L },
    )

fun NoteRow.toDomain(): Note = Note(id, item_id, body, created_at, updated_at)

fun Note.toRow(): NoteRow = NoteRow(id, itemId, body, createdAt, updatedAt)

fun PlaylistRow.toDomain(): Playlist =
    Playlist(id, name, sort_index, created_at, updated_at, deleted_at, resume_entry_id, play_from_start != 0L)

fun Playlist.toRow(): PlaylistRow =
    PlaylistRow(
        id,
        name,
        sortIndex,
        createdAt,
        updatedAt,
        deletedAt,
        resumeEntryId,
        if (playFromStart) 1L else 0L,
    )

fun Playlist_entry.toDomain(): PlaylistEntry = PlaylistEntry(id, playlist_id, item_id, episode_id, position, added_at)

fun PlaylistEntry.toRow(): Playlist_entry = Playlist_entry(id, playlistId, itemId, episodeId, position, addedAt)

fun Engagement_event.toDomain(): EngagementEvent =
    EngagementEvent(
        id,
        item_id,
        EventType.from(type),
        occurred_at,
        duration_seconds,
        is_estimated != 0L,
        created_at,
        episode_id,
        track_id,
    )

fun EngagementEvent.toRow(): Engagement_event =
    Engagement_event(
        id,
        itemId,
        type.raw,
        occurredAt,
        durationSeconds,
        if (isEstimated) 1L else 0L,
        createdAt,
        episodeId,
        trackId,
    )
