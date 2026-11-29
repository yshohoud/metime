package app.metime.core.navigation

import app.metime.core.platform.Clock
import app.metime.core.settings.LastAreaValue
import app.metime.core.settings.SettingKeys
import app.metime.core.settings.SettingsRepository
import app.metime.core.settings.lastAreaFields
import app.metime.core.settings.mergeJson
import app.metime.core.settings.settingsJson
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.jsonObject
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration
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
 * shells record the area on screen on every change and when the app goes to the background, so
 * the timestamp is when the user last left and the area is what they were looking at (T124).
 */
class NavigationStateStore internal constructor(
    private val settings: SettingsRepository,
    private val clock: Clock,
    /** The core's library thread: every database call runs there, never on the caller's thread. */
    private val libraryContext: CoroutineContext,
) {
    /** The area to open at launch. */
    @Throws(Exception::class)
    suspend fun initialArea(): Area =
        withContext(libraryContext) {
            val saved = load()
            val area = saved?.let { Area.fromWire(it.area) }
            if (saved != null && area != null && isRecent(saved.at)) area else Area.LIBRARY
        }

    /**
     * The area to show when a still-running app comes back to the foreground: [current] if the user
     * left less than 24 hours ago, otherwise the Library.
     */
    @Throws(Exception::class)
    suspend fun areaOnReturn(current: Area): Area =
        withContext(libraryContext) {
            val saved = load() ?: return@withContext current
            if (isRecent(saved.at)) current else Area.LIBRARY
        }

    /** Call on every area change. */
    @Throws(Exception::class)
    suspend fun recordArea(area: Area) = withContext(libraryContext) { save(area) }

    /** Call when the app goes to the background, with the area on screen. */
    @Throws(Exception::class)
    suspend fun recordBackgrounded(current: Area) = withContext(libraryContext) { save(current) }

    /** Left between 0 and 24 hours ago. A time in the future (the clock moved back) doesn't count. */
    private fun isRecent(atMillis: Long): Boolean {
        val elapsed = clock.now() - Instant.fromEpochMilliseconds(atMillis)
        return elapsed >= Duration.ZERO && elapsed < RESTORE_WINDOW
    }

    private fun save(area: Area) {
        val update = LastAreaValue(area.wireName, clock.now().toEpochMilliseconds())
        val json = settingsJson.encodeToJsonElement(LastAreaValue.serializer(), update).jsonObject
        settings.writeRaw(
            SettingKeys.LAST_AREA,
            mergeJson(settings.readRaw(SettingKeys.LAST_AREA), json, lastAreaFields),
        )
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
