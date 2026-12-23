package app.metime.core.lookup

import app.metime.core.shows.FeedUrls
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull

/** Reading and updating an item's metadata JSON (data-model.md content_item.metadata). */
internal object Metadata {
    fun read(metadata: String): JsonObject =
        try {
            Json.parseToJsonElement(metadata) as? JsonObject ?: JsonObject(emptyMap())
        } catch (_: SerializationException) {
            JsonObject(emptyMap())
        }

    /** [metadata] with [updates] applied; null values leave a key as it is. Unknown keys are kept (invariant 5). */
    fun with(
        metadata: String,
        updates: Map<String, JsonElement?>,
    ): String {
        val merged = read(metadata).toMutableMap()
        updates.forEach { (key, value) -> if (value != null) merged[key] = value }
        return JsonObject(merged).toString()
    }

    fun pictureStep(metadata: String): String? =
        (read(metadata)["picture_step"] as? JsonPrimitive)?.takeIf { it.isString }?.content

    fun isPictureKept(metadata: String): Boolean =
        (read(metadata)["picture_kept"] as? JsonPrimitive)?.booleanOrNull == true

    /**
     * When an album's cover was found online (feature 007 R14), as the kept picture's version: it
     * changes each time the picture at the same path is replaced. Null when none was found.
     */
    fun coverVersion(metadata: String): String? =
        (read(metadata)["cover_found_at"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull?.toString()

    /** Whether an album's cover was found online, so the music catalogue has the album (feature 007 R14). */
    fun isCoverFoundOnline(metadata: String): Boolean =
        (read(metadata)["cover_lookup"] as? JsonPrimitive)?.takeIf { it.isString }?.content == "found"

    /** Whether an album's kept picture is its artist's photo, not a cover (feature 007 R15). */
    fun isArtistPhoto(metadata: String): Boolean = isPictureKept(metadata) && "artist_photo_page" in read(metadata)

    /** The https feed a saved page announced (feature 005 scenario 5.3), or null. */
    fun followableFeed(metadata: String): String? =
        (read(metadata)["followable_feed"] as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.content
            ?.takeIf(FeedUrls::isSecure)

    /** The poster or author a lookup found, or null. */
    fun author(metadata: String): String? =
        (read(metadata)["author"] as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.content
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
}
