package app.metime.core.library.model

/** data-model.md, content_item. Timestamps are UTC epoch milliseconds. */
data class ContentItem(
    val id: String,
    val kind: ItemKind,
    val source: String,
    val url: String?,
    val localRef: String?,
    val title: String,
    val thumbnailUrl: String?,
    val durationSeconds: Long?,
    val state: ItemState = ItemState.Unplayed,
    val progressSeconds: Long = 0,
    val availability: Availability = Availability.Available,
    val enrichmentStatus: EnrichmentStatus = EnrichmentStatus.Pending,
    val metadata: String = "{}",
    val savedAt: Long,
    val createdAt: Long,
    val updatedAt: Long,
)

/** data-model.md, note. */
data class Note(
    val id: String,
    val itemId: String,
    val body: String,
    val createdAt: Long,
    val updatedAt: Long,
)

/** data-model.md, playlist. */
data class Playlist(
    val id: String,
    val name: String,
    val sortIndex: Long,
    val createdAt: Long,
    val updatedAt: Long,
)

/** data-model.md, playlist_entry. */
data class PlaylistEntry(
    val playlistId: String,
    val itemId: String,
    val position: Long,
    val addedAt: Long,
)

/** data-model.md, engagement_event. */
data class EngagementEvent(
    val id: String,
    val itemId: String,
    val type: EventType,
    val occurredAt: Long,
    val durationSeconds: Long?,
    val isEstimated: Boolean,
    val createdAt: Long,
)
