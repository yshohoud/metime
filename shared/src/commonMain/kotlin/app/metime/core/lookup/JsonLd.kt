package app.metime.core.lookup

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** JSON and JSON-LD reading for the details lookup (research.md R6). Untrusted input; never throws. */
internal object JsonLd {
    private const val SECONDS_PER_MINUTE = 60L
    private const val SECONDS_PER_HOUR = 3_600L
    private const val SECONDS_PER_DAY = 86_400L

    private val json = Json { isLenient = true }
    private val isoDuration = Regex("^P(?:(\\d+)D)?(?:T(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+)(?:\\.\\d+)?S)?)?$")

    fun parse(text: String): JsonElement? =
        try {
            json.parseToJsonElement(text)
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }

    /** Every object in a JSON-LD block, including `@graph` members. */
    fun objects(element: JsonElement): List<JsonObject> =
        when (element) {
            is JsonArray -> element.flatMap(::objects)
            is JsonObject -> listOf(element) + ((element["@graph"] as? JsonArray)?.flatMap(::objects) ?: emptyList())
            else -> emptyList()
        }

    fun types(obj: JsonObject): List<String> =
        when (val type = obj["@type"]) {
            is JsonPrimitive -> listOfNotNull(type.contentOrNull)
            is JsonArray -> type.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            else -> emptyList()
        }

    /** An ISO 8601 duration ("PT1H2M3S") in seconds, or null. */
    fun isoSeconds(text: String): Long? {
        val parts = isoDuration.matchEntire(text.trim())?.groupValues?.drop(1) ?: return null
        if (parts.all { it.isEmpty() }) return null
        val units = listOf(SECONDS_PER_DAY, SECONDS_PER_HOUR, SECONDS_PER_MINUTE, 1L)
        return parts.zip(units).sumOf { (value, unit) -> (value.toLongOrNull() ?: 0) * unit }
    }
}
