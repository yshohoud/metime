package app.metime.core.library.model

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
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
@Suppress("TooManyFunctions") // One check per stored field, in the one place every write goes through.
object Validation {
    const val TITLE_MAX = 500
    const val NOTE_BODY_MAX = 20_000
    const val PLAYLIST_NAME_MAX = 100

    // Feature 003 (data-model.md, schema v2).
    const val IDENTITY_KEY_MAX = 2_100
    const val SHARED_TEXT_MAX = 10_000
    const val SHARED_FROM_APP_MAX = 200
    const val LOOKUP_ATTEMPTS_MAX = 6L
    const val LOOKUP_OUTCOME_MAX = 40

    private val urlPattern = Regex("^(https?)://([^/?#\\s]+)([^\\s]*)$", RegexOption.IGNORE_CASE)
    private val uuidPattern = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")

    fun newId(): String = Uuid.random().toString()

    /** A lowercase UUID, as every id in the library. */
    fun isId(value: String): Boolean = uuidPattern.matches(value)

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

    /**
     * Text rules shared by titles, note bodies and playlist names: 1 to [max] characters, counted as
     * SQLite counts them (code points, not UTF-16 units), and no NUL characters, which SQLite's
     * `length()` stops at, so the schema's CHECK would reject them.
     */
    private fun text(
        field: String,
        value: String,
        max: Int,
    ) {
        rule(field, '\u0000' !in value, "must not contain NUL characters")
        rule(field, codePoints(value) in 1..max, "must be 1–$max characters")
    }

    /** Number of Unicode code points: a surrogate pair counts once. */
    internal fun codePoints(value: String): Int {
        var count = 0
        var i = 0
        while (i < value.length) {
            val high = value[i]
            i += if (high.isHighSurrogate() && i + 1 < value.length && value[i + 1].isLowSurrogate()) 2 else 1
            count++
        }
        return count
    }

    private fun isJsonObject(value: String): Boolean =
        try {
            Json.parseToJsonElement(value) is JsonObject
        } catch (_: SerializationException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }

    /** content_item.url: absolute http or https URL (Constitution X: untrusted input). */
    fun isAllowedUrl(url: String): Boolean {
        val match = urlPattern.matchEntire(url) ?: return false
        val host = match.groupValues[2].substringAfterLast('@').substringBefore(':')
        return host.isNotEmpty() && url.length <= URL_MAX
    }

    fun validate(item: ContentItem): ContentItem {
        requireId("content_item.id", item.id)
        when (item.kind) {
            ItemKind.LocalMedia, ItemKind.Album ->
                rule("content_item.local_ref", !item.localRef.isNullOrEmpty(), "required for local items")
            // A kind from a newer version may point to a URL or a local file (forward compatibility).
            is ItemKind.Unknown ->
                rule(
                    "content_item.url",
                    item.url != null || !item.localRef.isNullOrEmpty(),
                    "url or local_ref required",
                )
            else -> rule("content_item.url", item.url != null, "required unless local_media")
        }
        rule("content_item.url", item.url == null || isAllowedUrl(item.url), "must be an absolute http(s) URL")
        text("content_item.title", item.title, TITLE_MAX)
        rule("content_item.metadata", isJsonObject(item.metadata), "must be a JSON object")
        rule("content_item.source", item.source.isNotEmpty(), "required")
        rule("content_item.duration_seconds", (item.durationSeconds ?: 0) >= 0, "must be ≥ 0")
        rule("content_item.progress_seconds", item.progressSeconds >= 0, "must be ≥ 0")
        // Feature 003 columns: deletion, identity and what came with the share.
        rule("content_item.deleted_at", (item.deletedAt ?: 0) >= 0, "must be ≥ 0")
        rule(
            "content_item.identity_key",
            item.url == null || !item.identityKey.isNullOrEmpty(),
            "required when url is set",
        )
        item.identityKey?.let { text("content_item.identity_key", it, IDENTITY_KEY_MAX) }
        validateSharedText(item.sharedText)
        item.sharedFromApp?.let { text("content_item.shared_from_app", it, SHARED_FROM_APP_MAX) }
        rule(
            "content_item.shared_from_basis",
            item.sharedFromApp == null || item.sharedFromBasis != null,
            "required when shared_from_app is set",
        )
        rule(
            "content_item.progress_seconds",
            item.durationSeconds == null || item.progressSeconds <= item.durationSeconds,
            "must not exceed duration_seconds",
        )
        return item
    }

    /** content_item.shared_text alone, for writes that change only it (a repeat share). */
    fun validateSharedText(sharedText: String?) {
        sharedText?.let { text("content_item.shared_text", it, SHARED_TEXT_MAX) }
    }

    fun validate(lookup: DetailsLookup): DetailsLookup {
        requireId("details_lookup.item_id", lookup.itemId)
        rule("details_lookup.purpose", lookup.purpose.raw.isNotEmpty(), "required")
        rule("details_lookup.attempts", lookup.attempts in 0..LOOKUP_ATTEMPTS_MAX, "must be 0–$LOOKUP_ATTEMPTS_MAX")
        rule("details_lookup.next_attempt_at", lookup.nextAttemptAt >= 0, "must be ≥ 0")
        lookup.lastOutcome?.let { text("details_lookup.last_outcome", it, LOOKUP_OUTCOME_MAX) }
        return lookup
    }

    fun validate(note: Note): Note {
        requireId("note.id", note.id)
        requireId("note.item_id", note.itemId)
        text("note.body", note.body, NOTE_BODY_MAX)
        return note
    }

    fun validate(playlist: Playlist): Playlist {
        requireId("playlist.id", playlist.id)
        val trimmed = playlist.name.trim()
        text("playlist.name", trimmed, PLAYLIST_NAME_MAX)
        return playlist.copy(name = trimmed)
    }

    fun validate(entry: PlaylistEntry): PlaylistEntry {
        requireId("playlist_entry.id", entry.id)
        requireId("playlist_entry.playlist_id", entry.playlistId)
        rule("playlist_entry.item_id", (entry.itemId == null) != (entry.episodeId == null), "exactly one target")
        entry.itemId?.let { requireId("playlist_entry.item_id", it) }
        entry.episodeId?.let { requireId("playlist_entry.episode_id", it) }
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
