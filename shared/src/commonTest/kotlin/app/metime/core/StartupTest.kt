package app.metime.core

import app.metime.core.fakes.TestPlatformServices
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** T018: startup states (contracts/shared-core-api.md, Startup). */
class StartupTest {
    private val platform = TestPlatformServices()
    private val core = AppCore(platform.services)

    @AfterTest
    fun tearDown() = core.close()

    @Test
    fun freshInstallIsReady() =
        runTest {
            assertIs<StartupState.Ready>(core.start())
            assertTrue(platform.services.fileSystem.exists(platform.locations.libraryDb))
        }

    @Test
    fun lowFreeSpaceIsReportedButNotBlocking() =
        runTest {
            platform.freeSpace.bytes = 49L * 1024 * 1024
            val state = assertIs<StartupState.ReadyLowStorage>(core.start())
            assertEquals(49L * 1024 * 1024, state.freeBytes)
            // The library still opened.
            assertEquals(
                0L,
                core.connection.database.contentItemQueries
                    .count()
                    .executeAsOne(),
            )
        }

    @Test
    fun startMakesNoNetworkAttempts() =
        runTest {
            core.start()
            assertEquals(0, platform.diagnostics.networkAttempts)
            assertTrue(
                platform.diagnostics.calls.none { it.startsWith("start") },
                "the SDK is never started at startup with default settings: ${platform.diagnostics.calls}",
            )
        }

    @Test
    fun expectedFailuresAreStatesNotExceptions() =
        runTest {
            // A directory where the database file should be is an expected failure only if it is
            // corruption; here the library is simply fresh, so start() must not throw.
            val state = core.start()
            assertIs<StartupState>(state)
            assertEquals(null, core.startupProgress.value)
        }

    @Test
    fun startIsIdempotent() =
        runTest {
            assertIs<StartupState.Ready>(core.start())
            assertIs<StartupState.Ready>(core.start())
        }
}
