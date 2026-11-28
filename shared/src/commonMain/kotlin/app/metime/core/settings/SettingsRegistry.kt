package app.metime.core.settings

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Setting keys (data-model.md settings registry, `setting.key`). */
object SettingKeys {
    const val CRASH_REPORTS = "privacy.crash_reports"
    const val USAGE_DIAGNOSTICS = "privacy.usage_diagnostics"
    const val LAST_AREA = "nav.last_area"
}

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

/** Defaults for every key this version knows. Data-sharing options default to off (Constitution III). */
object SettingsRegistry {
    private val defaults: Map<String, String?> =
        mapOf(
            SettingKeys.CRASH_REPORTS to settingsJson.encodeToString(ConsentValue(enabled = false)),
            SettingKeys.USAGE_DIAGNOSTICS to settingsJson.encodeToString(ConsentValue(enabled = false)),
            SettingKeys.LAST_AREA to null,
        )

    val keys: Set<String> get() = defaults.keys

    /** The default JSON value for [key], or null when the key has no default. */
    fun default(key: String): String? = defaults[key]
}
