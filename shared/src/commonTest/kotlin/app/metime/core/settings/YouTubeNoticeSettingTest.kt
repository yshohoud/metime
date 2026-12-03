package app.metime.core.settings

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.fakes.TestPlatformServices
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Instant

/** T043 (FR-026, research R11, YouTube Developer Policies III.A): the one-time YouTube notice. */
class YouTubeNoticeSettingTest {
    private val platform = TestPlatformServices()
    private val core = AppCore(platform.services)

    @AfterTest
    fun tearDown() = core.close()

    @Test
    fun theNoticeIsShownUntilAccepted() =
        runTest {
            assertIs<StartupState.Ready>(core.start())
            assertNull(core.settings.current.value.youtubeNoticeAcceptedAt)
            val at = Instant.fromEpochMilliseconds(1_764_000_000_000)
            core.settings.acceptYouTubeNotice(at)
            assertEquals(at, core.settings.current.value.youtubeNoticeAcceptedAt)
            core.shutdown()
            core.start()
            assertEquals(at, core.settings.current.value.youtubeNoticeAcceptedAt, "kept")
        }

    @Test
    fun anUnreadableValueMeansNotYetAccepted() =
        runTest {
            assertIs<StartupState.Ready>(core.start())
            core.settings.writeRaw(SettingKeys.YOUTUBE_NOTICE, "garbage")
            core.shutdown()
            core.start()
            assertNull(core.settings.current.value.youtubeNoticeAcceptedAt)
        }
}
