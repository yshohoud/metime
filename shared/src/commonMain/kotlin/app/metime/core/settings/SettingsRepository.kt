package app.metime.core.settings

import app.metime.core.platform.Clock
import app.metime.db.LibraryDatabase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.jsonObject
import kotlin.coroutines.CoroutineContext
import kotlin.time.Instant

data class Consent(
    val enabled: Boolean,
    val consentedAt: Instant?,
)

data class Settings(
    val crashReports: Consent,
    val usageDiagnostics: Consent,
)

/** Typed access to the settings stored in the library (T029, contracts/shared-core-api.md, Settings). */
class SettingsRepository internal constructor(
    private val database: LibraryDatabase,
    private val clock: Clock,
    /** The core's library thread: every database call runs there, never on the caller's thread. */
    private val libraryContext: CoroutineContext,
) {
    private val state = MutableStateFlow(load())

    val current: StateFlow<Settings> = state.asStateFlow()

    /** Told about every change right after it's saved (the core wires diagnostics to it). */
    internal var onChanged: ((Settings) -> Unit)? = null

    /** Enabling requires the time the user confirmed the disclosure (FR-016). */
    @Throws(Exception::class)
    suspend fun setCrashReports(
        enabled: Boolean,
        consentedAt: Instant?,
    ) = setConsent(SettingKeys.CRASH_REPORTS, enabled, consentedAt)

    @Throws(Exception::class)
    suspend fun setUsageDiagnostics(
        enabled: Boolean,
        consentedAt: Instant?,
    ) = setConsent(SettingKeys.USAGE_DIAGNOSTICS, enabled, consentedAt)

    private suspend fun setConsent(
        key: String,
        enabled: Boolean,
        consentedAt: Instant?,
    ) {
        require(!enabled || consentedAt != null) { "Enabling $key requires consentedAt" }
        val value = ConsentValue(enabled, if (enabled) consentedAt?.toEpochMilliseconds() else null)
        withContext(libraryContext) {
            // Fail closed (T144): an opt-out takes effect before it is saved, so a failed save
            // can't leave capture running.
            if (!enabled) onChanged?.invoke(withConsent(state.value, key, Consent(false, null)))
            val update = settingsJson.encodeToJsonElement(ConsentValue.serializer(), value).jsonObject
            writeRaw(key, mergeJson(storedRaw(key), update, consentFields))
            state.value = load()
            onChanged?.invoke(state.value)
        }
    }

    /** The stored value only (no default), used when merging. */
    private fun storedRaw(key: String): String? =
        database.settingQueries
            .get(key)
            .executeAsOneOrNull()
            ?.value_

    internal fun readRaw(key: String): String? =
        database.settingQueries
            .get(key)
            .executeAsOneOrNull()
            ?.value_ ?: SettingsRegistry.default(key)

    /** Persists before anything observes the change (FR-018). */
    internal fun writeRaw(
        key: String,
        json: String,
    ) {
        database.settingQueries.upsert(key, json, clock.now().toEpochMilliseconds())
    }

    private fun withConsent(
        settings: Settings,
        key: String,
        consent: Consent,
    ): Settings =
        when (key) {
            SettingKeys.CRASH_REPORTS -> settings.copy(crashReports = consent)
            SettingKeys.USAGE_DIAGNOSTICS -> settings.copy(usageDiagnostics = consent)
            else -> settings
        }

    private fun defaultOn(key: String): Boolean =
        SettingsRegistry.default(key)?.let(SettingsRegistry::parseConsent)?.enabled ?: false

    private fun load(): Settings =
        Settings(
            crashReports = consent(SettingKeys.CRASH_REPORTS),
            usageDiagnostics = consent(SettingKeys.USAGE_DIAGNOSTICS),
        )

    /**
     * With nothing stored, the default applies (on, Constitution III v2.0). A stored value that
     * can't be read, or says enabled without the time the user turned it on, counts as off: it
     * may be a damaged opt-out, which must never turn back on (T125).
     */
    private fun consent(key: String): Consent {
        val stored = storedRaw(key) ?: return Consent(enabled = defaultOn(key), consentedAt = null)
        val value = SettingsRegistry.parseConsent(stored) ?: return Consent(false, null)
        val consentedAt = value.consentedAt?.let(Instant::fromEpochMilliseconds)
        return Consent(enabled = value.enabled && consentedAt != null, consentedAt = consentedAt)
    }
}
