package app.metime.core.navigation

import app.metime.core.platform.Clock
import app.metime.core.settings.LastAreaValue
import app.metime.core.settings.SettingKeys
import app.metime.core.settings.SettingsRepository
import app.metime.core.settings.settingsJson
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/** The four main areas (FR-003). */
enum class Area(
    val wireName: String,
) {
    LIBRARY("library"),
    PLAYLISTS("playlists"),
    INSIGHTS("insights"),
    SETTINGS("settings"),
    ;

    companion object {
        fun fromWire(name: String): Area? = entries.firstOrNull { it.wireName == name }
    }
}

/**
 * Restores the area the user was in if they left the app less than 24 hours ago (FR-006). The
 * timestamp is refreshed on every area change and whenever the app goes to the background, so it
 * records when the user last left (data-model.md, `nav.last_area`).
 */
class NavigationStateStore internal constructor(
    private val settings: SettingsRepository,
    private val clock: Clock,
    /** The core's library thread: every database call runs there, never on the caller's thread. */
    private val libraryContext: CoroutineContext,
) {
    @Throws(Exception::class)
    suspend fun initialArea(): Area =
        withContext(libraryContext) {
            val saved = load() ?: return@withContext Area.LIBRARY
            val leftAt = Instant.fromEpochMilliseconds(saved.at)
            val area = Area.fromWire(saved.area) ?: return@withContext Area.LIBRARY
            if (clock.now() - leftAt < RESTORE_WINDOW) area else Area.LIBRARY
        }

    /** Call on every area change. */
    @Throws(Exception::class)
    suspend fun recordArea(area: Area) = withContext(libraryContext) { save(area.wireName) }

    /** Call when the app goes to the background. Does nothing if no area was ever recorded. */
    @Throws(Exception::class)
    suspend fun recordBackgrounded() =
        withContext(libraryContext) {
            val saved = load() ?: return@withContext
            save(saved.area)
        }

    private fun save(area: String) {
        val value = LastAreaValue(area, clock.now().toEpochMilliseconds())
        settings.writeRaw(SettingKeys.LAST_AREA, settingsJson.encodeToString(value))
    }

    private fun load(): LastAreaValue? {
        val raw = settings.readRaw(SettingKeys.LAST_AREA) ?: return null
        return try {
            settingsJson.decodeFromString<LastAreaValue>(raw)
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private companion object {
        val RESTORE_WINDOW = 24.hours
    }
}
