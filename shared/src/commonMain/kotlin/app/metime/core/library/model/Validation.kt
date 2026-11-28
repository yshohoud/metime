package app.metime.core.library.model

import kotlin.uuid.Uuid

/** Why a record was rejected. Messages never contain the user's content (Constitution X). */
class ValidationException(
    val field: String,
    reason: String,
) : IllegalArgumentException("$field: $reason")

/**
 * Validation rules from data-model.md. Every write, including recovery (research.md R4), goes
 * through these, so the same rules hold no matter how a row arrives.
 */
object Validation {
    const val TITLE_MAX = 500
    const val NOTE_BODY_MAX = 20_000
    const val PLAYLIST_NAME_MAX = 100

    private val urlPattern = Regex("^(https?)://([^/?#\\s]+)([^\\s]*)$", RegexOption.IGNORE_CASE)
    private val uuidPattern = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")

    fun newId(): String = Uuid.random().toString()

    fun requireId(
        field: String,
        value: String,
    ) = rule(field, uuidPattern.matches(value), "must be a lowercase UUID")

    /** Throws [ValidationException] for [field] unless [condition] holds. */
    private fun rule(
        field: String,
        condition: Boolean,
        reason: String,
    ) {
        if (!condition) throw ValidationException(field, reason)
    }

    /** content_item.url: absolute http or https URL (Constitution X: untrusted input). */
    fun isAllowedUrl(url: String): Boolean {
        val match = urlPattern.matchEntire(url) ?: return false
        val host = match.groupValues[2].substringAfterLast('@').substringBefore(':')
        return host.isNotEmpty() && url.length <= URL_MAX
    }

    fun validate(item: ContentItem): ContentItem {
        requireId("content_item.id", item.id)
        if (item.kind == ItemKind.LocalMedia) {
            rule("content_item.local_ref", !item.localRef.isNullOrEmpty(), "required for local_media")
        } else {
            rule("content_item.url", item.url != null, "required unless local_media")
        }
        rule("content_item.url", item.url == null || isAllowedUrl(item.url), "must be an absolute http(s) URL")
        rule("content_item.title", item.title.length in 1..TITLE_MAX, "must be 1–$TITLE_MAX characters")
        rule("content_item.source", item.source.isNotEmpty(), "required")
        rule("content_item.duration_seconds", (item.durationSeconds ?: 0) >= 0, "must be ≥ 0")
        rule("content_item.progress_seconds", item.progressSeconds >= 0, "must be ≥ 0")
        rule(
            "content_item.progress_seconds",
            item.durationSeconds == null || item.progressSeconds <= item.durationSeconds,
            "must not exceed duration_seconds",
        )
        return item
    }

    fun validate(note: Note): Note {
        requireId("note.id", note.id)
        requireId("note.item_id", note.itemId)
        rule("note.body", note.body.length in 1..NOTE_BODY_MAX, "must be 1–$NOTE_BODY_MAX characters")
        return note
    }

    fun validate(playlist: Playlist): Playlist {
        requireId("playlist.id", playlist.id)
        val trimmed = playlist.name.trim()
        rule(
            "playlist.name",
            trimmed.length in 1..PLAYLIST_NAME_MAX,
            "must be 1–$PLAYLIST_NAME_MAX characters after trimming",
        )
        return playlist.copy(name = trimmed)
    }

    fun validate(entry: PlaylistEntry): PlaylistEntry {
        requireId("playlist_entry.playlist_id", entry.playlistId)
        requireId("playlist_entry.item_id", entry.itemId)
        rule("playlist_entry.position", entry.position >= 0, "must be ≥ 0")
        return entry
    }

    fun validate(event: EngagementEvent): EngagementEvent {
        requireId("engagement_event.id", event.id)
        requireId("engagement_event.item_id", event.itemId)
        event.durationSeconds?.let {
            if (it <
                0
            ) {
                throw ValidationException("engagement_event.duration_seconds", "must be ≥ 0")
            }
        }
        if (event.type == EventType.TimeSpent && event.durationSeconds == null) {
            throw ValidationException("engagement_event.duration_seconds", "required for time_spent")
        }
        return event
    }

    private const val URL_MAX = 8_192
}
