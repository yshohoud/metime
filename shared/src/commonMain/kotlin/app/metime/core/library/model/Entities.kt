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
    /** When the user deleted it; null while it's live (feature 003). */
    val deletedAt: Long? = null,
    /** What makes two links the same item (feature 003, research.md R4); null only without a URL. */
    val identityKey: String?,
    /** Text that came with the share besides the link. Never leaves the device. */
    val sharedText: String? = null,
    /** The app it was shared from, when known (feature 003, research.md R8). */
    val sharedFromApp: String? = null,
    val sharedFromBasis: SharingBasis? = null,
    /** Whether anyone can see it signed out; null while not known (Facebook only so far). */
    val visibility: Visibility? = null,
    /** Whether its source's embed player shows it; null while not known (Facebook only so far). */
    val embeddable: Boolean? = null,
)

/** data-model.md, details_lookup (feature 003): a lookup waiting to run or be retried. */
data class DetailsLookup(
    val itemId: String,
    val purpose: LookupPurpose,
    val attempts: Long,
    val nextAttemptAt: Long,
    val lastOutcome: String?,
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
    /** Feature 006: set while deleted (Undo is offered), purged a day later. */
    val deletedAt: Long? = null,
    /** Feature 006: the entry the last play-through stopped on. */
    val resumeEntryId: String? = null,
    /** Feature 006: the last play-through was "Play from the beginning". */
    val playFromStart: Boolean = false,
) {
    override fun toString(): String = "Playlist(sortIndex=$sortIndex, deleted=${deletedAt != null})"
}

/** data-model.md, playlist_entry: exactly one of [itemId] and [episodeId] (feature 006). */
data class PlaylistEntry(
    val id: String,
    val playlistId: String,
    val itemId: String?,
    val episodeId: String?,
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
    /** The show's episode the event is about (feature 005); [itemId] is then the show's item. */
    val episodeId: String? = null,
    /** The album's track the event is about (feature 007); [itemId] is then the album's item. */
    val trackId: String? = null,
)
