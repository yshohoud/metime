package app.metime.core.settings

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** Setting keys (data-model.md settings registry, `setting.key`). */
object SettingKeys {
    const val CRASH_REPORTS = "privacy.crash_reports"
    const val USAGE_DIAGNOSTICS = "privacy.usage_diagnostics"
    const val LAST_AREA = "nav.last_area"

    /** Feature 004 (FR-026): when the one-time YouTube notice was accepted, `{ "at": <ms> }`. */
    const val YOUTUBE_NOTICE = "youtube.notice_accepted_at"

    /** Feature 004 (FR-055): open items in their source app, `{ "enabled": bool }`; on by default. */
    const val OPEN_IN_SOURCE_APP = "open.in_source_app"

    /**
     * Play next automatically, `{ "enabled": bool }`; on by default: a playlist moves on when an item
     * ends, and a podcast episode played on its own is followed by its show's next newer one.
     */
    const val AUTO_PLAY_NEXT = "playback.auto_play_next"

    /**
     * Feature 007: find covers online for albums from the user's folders, `{ "enabled": bool }`; on
     * by default (constitution III, "Album covers for local music").
     */
    const val MUSIC_COVERS_ONLINE = "music.covers_online"
}

@Serializable
internal data class EnabledValue(
    val enabled: Boolean,
)

@Serializable
internal data class AcceptedValue(
    val at: Long,
)

@Serializable
internal data class ConsentValue(
    val enabled: Boolean,
    @SerialName("consented_at") val consentedAt: Long? = null,
)

@Serializable
internal data class LastAreaValue(
    val area: String,
    val at: Long,
)

internal val settingsJson =
    Json {
        explicitNulls = false
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

/**
 * Writes [update]'s fields over [existing] JSON, keeping fields this version doesn't know (written
 * by a newer version) and dropping the [known] fields first so stale values never linger.
 */
internal fun mergeJson(
    existing: String?,
    update: JsonObject,
    known: Set<String>,
): String {
    val base =
        existing?.let {
            try {
                settingsJson.parseToJsonElement(it) as? JsonObject
            } catch (_: SerializationException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
        } ?: JsonObject(emptyMap())
    return JsonObject(base.filterKeys { it !in known } + update).toString()
}

internal val consentFields = setOf("enabled", "consented_at")
internal val lastAreaFields = setOf("area", "at")

/**
 * Defaults for every key this version knows. Crash reports and usage diagnostics are on by default
 * and can be turned off in Settings (Constitution III v2.0); anything added later that shares data
 * beyond them defaults to off.
 */
object SettingsRegistry {
    private val defaults: Map<String, String?> =
        mapOf(
            SettingKeys.CRASH_REPORTS to settingsJson.encodeToString(ConsentValue(enabled = true)),
            SettingKeys.USAGE_DIAGNOSTICS to settingsJson.encodeToString(ConsentValue(enabled = true)),
            SettingKeys.LAST_AREA to null,
            SettingKeys.YOUTUBE_NOTICE to null,
            SettingKeys.OPEN_IN_SOURCE_APP to settingsJson.encodeToString(EnabledValue(enabled = true)),
            SettingKeys.AUTO_PLAY_NEXT to settingsJson.encodeToString(EnabledValue(enabled = true)),
            SettingKeys.MUSIC_COVERS_ONLINE to settingsJson.encodeToString(EnabledValue(enabled = true)),
        )

    val keys: Set<String> get() = defaults.keys

    /** The default JSON value for [key], or null when the key has no default. */
    fun default(key: String): String? = defaults[key]

    private val consentKeys = setOf(SettingKeys.CRASH_REPORTS, SettingKeys.USAGE_DIAGNOSTICS)

    /**
     * What repair may carry over for [key] (T125): a privacy setting that isn't a readable, proven
     * consent (enabled with a consent time) is turned off. Other values pass through unchanged.
     */
    fun sanitizeForRepair(
        key: String,
        value: String,
    ): String {
        if (key !in consentKeys) return value
        val consent = parseConsent(value)
        // Off, not the default: an unreadable value may be a damaged opt-out, which must never turn
        // back on (T125, Constitution III v2.0).
        return if (consent != null && (!consent.enabled || consent.consentedAt != null)) {
            value
        } else {
            settingsJson.encodeToString(ConsentValue(enabled = false))
        }
    }

    internal fun parseConsent(value: String): ConsentValue? =
        try {
            settingsJson.decodeFromString<ConsentValue>(value)
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
}
