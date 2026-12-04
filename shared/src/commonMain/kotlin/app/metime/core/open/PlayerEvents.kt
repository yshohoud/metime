package app.metime.core.open

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/** A message from an embed page (contracts/embed-bridge.md). Positions and lengths are seconds. */
sealed interface PlayerEvent {
    /** Player or post ready; a length of 0 means a live stream. */
    data class Ready(
        val durationSeconds: Double?,
    ) : PlayerEvent

    data class Playing(
        val positionSeconds: Double,
    ) : PlayerEvent

    data class Paused(
        val positionSeconds: Double,
    ) : PlayerEvent

    data class Position(
        val positionSeconds: Double,
        val durationSeconds: Double?,
    ) : PlayerEvent

    data object Ended : PlayerEvent

    data class Error(
        val kind: PlayerErrorKind,
    ) : PlayerEvent
}

/**
 * Parses embed-page messages (FR-052). The page is untrusted: anything over [MAX_LENGTH], not a flat
 * JSON object, with an unknown type or with a value of the wrong kind or out of range is dropped.
 */
object PlayerEvents {
    private const val MAX_LENGTH = 1_024
    private const val MAX_SECONDS = 86_400.0 * 7

    fun parse(json: String): PlayerEvent? {
        val message = json.takeIf { it.length <= MAX_LENGTH }?.let(::parseObject)?.takeIf { flat(it) } ?: return null
        return event(message)
    }

    private fun flat(message: JsonObject): Boolean = message.values.all { it is JsonPrimitive }

    private fun event(message: JsonObject): PlayerEvent? {
        val type = (message["type"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        return when (type) {
            "ready" -> optional(message, "duration")?.let { PlayerEvent.Ready(it.value) }
            "playing" -> seconds(message, "position")?.let { PlayerEvent.Playing(it) }
            "paused" -> seconds(message, "position")?.let { PlayerEvent.Paused(it) }
            "position" -> position(message)
            "ended" -> PlayerEvent.Ended
            "error" -> errorKind(message["kind"])?.let { PlayerEvent.Error(it) }
            else -> null
        }
    }

    private fun position(message: JsonObject): PlayerEvent? {
        val at = seconds(message, "position") ?: return null
        val duration = optional(message, "duration") ?: return null
        return PlayerEvent.Position(at, duration.value)
    }

    /** A number of seconds in range, or null. */
    private fun seconds(
        message: JsonObject,
        key: String,
    ): Double? =
        (message[key] as? JsonPrimitive)
            ?.takeIf { !it.isString }
            ?.doubleOrNull
            ?.takeIf { it.isFinite() && it in 0.0..MAX_SECONDS }

    /** An optional number of seconds: absent is fine (value null); present but invalid drops the message (null). */
    private fun optional(
        message: JsonObject,
        key: String,
    ): Optional? = if (!message.containsKey(key)) Optional(null) else seconds(message, key)?.let { Optional(it) }

    private class Optional(
        val value: Double?,
    )

    private fun parseObject(json: String): JsonObject? =
        try {
            Json.parseToJsonElement(json) as? JsonObject
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }

    private fun errorKind(value: Any?): PlayerErrorKind? =
        when ((value as? JsonPrimitive)?.takeIf { it.isString }?.content) {
            "not_embeddable" -> PlayerErrorKind.NOT_EMBEDDABLE
            "unavailable" -> PlayerErrorKind.UNAVAILABLE
            "network" -> PlayerErrorKind.NETWORK
            "other" -> PlayerErrorKind.OTHER
            else -> null
        }
}
