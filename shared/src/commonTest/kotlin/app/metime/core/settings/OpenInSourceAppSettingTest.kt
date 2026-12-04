package app.metime.core.settings

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.fakes.TestPlatformServices
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** "Open items in their apps" (feature 004 FR-055): off by default; when on, items open in their source app. */
class OpenInSourceAppSettingTest {
    private val platform = TestPlatformServices()
    private val core = AppCore(platform.services)

    @AfterTest
    fun tearDown() = core.close()

    @Test
    fun offByDefaultAndKeptWhenTurnedOn() =
        runTest {
            assertIs<StartupState.Ready>(core.start())
            assertFalse(core.settings.current.value.openInSourceApp, "off by default")
            assertEquals("""{"enabled":false}""", SettingsRegistry.default(SettingKeys.OPEN_IN_SOURCE_APP))
            core.settings.setOpenInSourceApp(true)
            assertTrue(core.settings.current.value.openInSourceApp)
            core.shutdown()
            core.start()
            assertTrue(core.settings.current.value.openInSourceApp, "kept")
            core.settings.setOpenInSourceApp(false)
            assertFalse(core.settings.current.value.openInSourceApp)
        }

    @Test
    fun anUnreadableValueMeansOff() =
        runTest {
            assertIs<StartupState.Ready>(core.start())
            core.settings.writeRaw(SettingKeys.OPEN_IN_SOURCE_APP, "garbage")
            core.shutdown()
            core.start()
            assertFalse(core.settings.current.value.openInSourceApp)
        }
}
