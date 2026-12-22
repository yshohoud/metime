package app.metime.core.navigation

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.fakes.exported
import app.metime.core.settings.SettingKeys
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/** T035, T124: restore the last area if the user left less than 24 hours ago (FR-006). */
class NavigationStateStoreTest {
    private val platform = TestPlatformServices()
    private val core = AppCore(platform.services)

    @AfterTest
    fun tearDown() = core.close()

    private suspend fun store(): NavigationStateStore {
        assertIs<StartupState.Ready>(core.start())
        return core.navigation
    }

    /** The last area as the app exports it, or null when none is kept. */
    private suspend fun stored(): String? =
        core
            .exported()
            .settings[SettingKeys.LAST_AREA]
            ?.toString()

    @Test
    fun noSavedAreaOpensLibrary() =
        runTest {
            assertEquals(Area.LIBRARY, store().initialArea())
        }

    @Test
    fun areaLeftJustUnderADayAgoIsRestored() =
        runTest {
            val store = store()
            store.recordArea(Area.PLAYLISTS)
            platform.clock.advance(23.hours + 59.minutes)
            assertEquals(Area.PLAYLISTS, store.initialArea())
        }

    @Test
    fun areaLeftADayOrMoreAgoOpensLibrary() =
        runTest {
            val store = store()
            store.recordArea(Area.INSIGHTS)
            platform.clock.advance(24.hours)
            assertEquals(Area.LIBRARY, store.initialArea())
        }

    @Test
    fun backgroundingRefreshesTheTimestamp() =
        runTest {
            val store = store()
            store.recordArea(Area.SETTINGS)
            platform.clock.advance(2.days)
            store.recordBackgrounded(Area.SETTINGS)
            platform.clock.advance(1.hours)
            // Chosen two days ago, but left an hour ago: restored.
            assertEquals(Area.SETTINGS, store.initialArea())
        }

    @Test
    fun recordAreaPersistsLastArea() =
        runTest {
            val store = store()
            store.recordArea(Area.PLAYLISTS)
            assertEquals("""{"area":"playlists","at":${platform.clock.current.toEpochMilliseconds()}}""", stored())
        }

    @Test
    fun backgroundingRecordsTheAreaOnScreen() =
        runTest {
            val store = store()
            store.recordBackgrounded(Area.INSIGHTS)
            platform.clock.advance(1.hours)
            assertEquals(Area.INSIGHTS, store.initialArea())
        }

    /** After the 24-hour fallback the user is in the Library; leaving must record the Library. */
    @Test
    fun theLibraryShownAfterTheFallbackIsWhatComesBack() =
        runTest {
            val store = store()
            store.recordArea(Area.INSIGHTS)
            platform.clock.advance(25.hours)
            val shown = store.initialArea()
            assertEquals(Area.LIBRARY, shown)
            store.recordBackgrounded(shown)
            platform.clock.advance(5.minutes)
            assertEquals(Area.LIBRARY, store.initialArea())
        }

    /** A still-running app that comes back after a day goes to the Library. */
    @Test
    fun returningAfterADayToARunningAppGoesToTheLibrary() =
        runTest {
            val store = store()
            store.recordBackgrounded(Area.PLAYLISTS)
            platform.clock.advance(26.hours)
            assertEquals(Area.LIBRARY, store.areaOnReturn(Area.PLAYLISTS))
            platform.clock.advance((-25).hours)
            assertEquals(Area.PLAYLISTS, store.areaOnReturn(Area.PLAYLISTS))
        }

    @Test
    fun aClockMovedBackwardsDoesNotRestoreTheArea() =
        runTest {
            val store = store()
            store.recordArea(Area.PLAYLISTS)
            platform.clock.advance((-3).hours)
            assertEquals(Area.LIBRARY, store.initialArea())
        }

    @Test
    fun unknownFieldsWrittenByANewerVersionSurvive() =
        runTest {
            val store = store()
            // A value with a field only a newer version writes: today's app can't produce it.
            core.connection.database.settingQueries.upsert(
                SettingKeys.LAST_AREA,
                """{"area":"playlists","at":1,"scroll":42}""",
                1L,
            )
            store.recordArea(Area.INSIGHTS)
            val value = stored().orEmpty()
            assertTrue(value.contains("\"scroll\":42"), value)
            assertTrue(value.contains("\"area\":\"insights\""), value)
        }
}
