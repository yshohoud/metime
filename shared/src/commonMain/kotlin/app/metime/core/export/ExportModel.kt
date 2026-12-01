package app.metime.core.export

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.time.Instant

/**
 * The export file's shapes (T094, contracts/library-export.schema.json). Field names are the
 * schema's; `content_item.local_ref` has no field here at all, so it can never be exported
 * (FR-020, Constitution III).
 */
@Serializable
internal data class AppDto(
    val version: String,
    val platform: String,
    val schemaVersion: Long,
)

@Serializable
internal data class ItemDto(
    val id: String,
    val kind: String,
    val source: String,
    val url: String?,
    val title: String,
    val thumbnailUrl: String?,
    val durationSeconds: Long?,
    val state: String,
    val progressSeconds: Long,
    val availability: String,
    val savedAt: String,
    val createdAt: String,
    val updatedAt: String,
    val metadata: JsonObject,
    val notes: List<NoteDto>,
    // Feature 003: what came with a share (data-model.md Export).
    val sharedText: String? = null,
    val sharedFromApp: String? = null,
    val sharedFromBasis: String? = null,
)

/** Feature 003 (FR-036): a deleted item's history, with nothing that identifies the item. */
@Serializable
internal data class DeletedItemDto(
    val id: String,
    val kind: String,
    val source: String,
    val durationSeconds: Long?,
    val deletedAt: String,
    val events: List<EventDto>,
)

@Serializable
internal data class NoteDto(
    val id: String,
    val body: String,
    val createdAt: String,
    val updatedAt: String,
)

@Serializable
internal data class PlaylistDto(
    val id: String,
    val name: String,
    val sortIndex: Long,
    val createdAt: String,
    val updatedAt: String,
    val itemIds: List<String>,
)

@Serializable
internal data class EventDto(
    val id: String,
    val itemId: String,
    val type: String,
    val occurredAt: String,
    val durationSeconds: Long?,
    val isEstimated: Boolean,
)

internal val exportJson =
    Json {
        encodeDefaults = true
        explicitNulls = true
    }

/** Epoch milliseconds → ISO 8601 UTC, as the schema's date-time format requires. */
internal fun isoTime(millis: Long): String = Instant.fromEpochMilliseconds(millis).toString()

/** Stored metadata is a JSON object; anything else is kept, as text, rather than dropped. */
internal fun metadataObject(raw: String): JsonObject =
    parsedOrNull(raw) as? JsonObject ?: JsonObject(mapOf(UNPARSED to JsonPrimitive(raw)))

/** Settings are stored as JSON; a value that isn't is exported as a string, never dropped. */
internal fun settingValue(raw: String): JsonElement = parsedOrNull(raw) ?: JsonPrimitive(raw)

private fun parsedOrNull(raw: String): JsonElement? =
    try {
        Json.parseToJsonElement(raw)
    } catch (_: kotlinx.serialization.SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

private const val UNPARSED = "_unparsedText"
