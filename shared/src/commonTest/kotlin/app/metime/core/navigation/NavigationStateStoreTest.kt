package app.metime.core.navigation

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.settings.SettingKeys
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/** T035: restore the last area if the user left less than 24 hours ago (FR-006). */
class NavigationStateStoreTest {
    private val platform = TestPlatformServices()
    private val core = AppCore(platform.services)

    @AfterTest
    fun tearDown() = core.close()

    private suspend fun store(): NavigationStateStore {
        assertIs<StartupState.Ready>(core.start())
        return core.navigation
    }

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
            store.recordBackgrounded()
            platform.clock.advance(1.hours)
            // Chosen two days ago, but left an hour ago: restored.
            assertEquals(Area.SETTINGS, store.initialArea())
        }

    @Test
    fun recordAreaPersistsLastArea() =
        runTest {
            val store = store()
            store.recordArea(Area.PLAYLISTS)
            val stored =
                core.connection.database.settingQueries
                    .get(SettingKeys.LAST_AREA)
                    .executeAsOne()
            assertEquals(
                """{"area":"playlists","at":${platform.clock.current.toEpochMilliseconds()}}""",
                stored.value_,
            )
        }

    @Test
    fun backgroundingWithNoAreaSavedStoresNothing() =
        runTest {
            val store = store()
            store.recordBackgrounded()
            assertEquals(
                null,
                core.connection.database.settingQueries
                    .get(SettingKeys.LAST_AREA)
                    .executeAsOneOrNull(),
            )
        }
}
