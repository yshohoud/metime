package app.metime.core.settings

import app.metime.core.platform.Clock
import app.metime.db.LibraryDatabase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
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
            writeRaw(key, settingsJson.encodeToString(value))
            state.value = load()
        }
    }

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

    private fun load(): Settings =
        Settings(
            crashReports = consent(SettingKeys.CRASH_REPORTS),
            usageDiagnostics = consent(SettingKeys.USAGE_DIAGNOSTICS),
        )

    /** A stored value that can't be parsed falls back to the safe default (off). */
    private fun consent(key: String): Consent {
        val raw = readRaw(key) ?: return Consent(false, null)
        val value =
            try {
                settingsJson.decodeFromString<ConsentValue>(raw)
            } catch (_: SerializationException) {
                ConsentValue(enabled = false)
            } catch (_: IllegalArgumentException) {
                ConsentValue(enabled = false)
            }
        return Consent(value.enabled, value.consentedAt?.let(Instant::fromEpochMilliseconds))
    }
}
