package app.metime.core.diagnostics

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.fakes.FaultyDriverFactory
import app.metime.core.fakes.FullDiskFileSystem
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.fakes.testDriverFactory
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

/** T070: diagnostics start only after opt-in, follow each setting at once, and stop cleanly (FR-016, FR-024). */
class DiagnosticsControllerTest {
    private val platform = TestPlatformServices()
    private val bridge = platform.diagnostics
    private val core = AppCore(platform.services)
    private val idFile = platform.locations.installIdFile
    private val fs = platform.services.fileSystem
    private val now = Instant.fromEpochMilliseconds(1_000)

    @AfterTest
    fun tearDown() = core.close()

    private suspend fun started() = assertTrue(core.start() !is StartupState.MigrationFailed)

    private fun starts() = bridge.calls.filter { it.startsWith("start") }

    /** Starts the core, turns both settings off and forgets the calls so far. */
    private suspend fun startedWithBothOff() {
        started()
        core.settings.setCrashReports(false, null)
        core.settings.setUsageDiagnostics(false, null)
        bridge.calls.clear()
    }

    /** Constitution III v2.0: both are on by default, so a fresh install starts capture at launch. */
    @Test
    fun aFreshInstallStartsBothKindsOfCapture() =
        runTest {
            started()
            assertEquals(listOf("start(crash=true, usage=true)"), starts())
            assertTrue(fs.exists(idFile), "a random install ID is created")
        }

    @Test
    fun withBothSettingsOffTheSdkIsNeverStarted() =
        runTest {
            startedWithBothOff()
            core.close()
            val again = AppCore(platform.services)
            try {
                assertTrue(again.start() !is StartupState.MigrationFailed)
                assertTrue(starts().isEmpty(), "${bridge.calls}")
                assertFalse(fs.exists(idFile))
            } finally {
                again.close()
            }
        }

    @Test
    fun crashReportsStartCrashCaptureOnly() =
        runTest {
            startedWithBothOff()
            core.settings.setCrashReports(true, now)
            assertEquals(listOf("start(crash=true, usage=false)"), starts())
            assertTrue(fs.exists(idFile), "the install ID is created when capture starts")
        }

    @Test
    fun usageDiagnosticsStartHandledErrorsAndPerformance() =
        runTest {
            startedWithBothOff()
            core.settings.setUsageDiagnostics(true, now)
            assertEquals(listOf("start(crash=false, usage=true)"), starts())
        }

    @Test
    fun turningOneOffChangesCaptureAtOnce() =
        runTest {
            started()
            core.settings.setUsageDiagnostics(false, null)
            assertEquals(listOf("start(crash=true, usage=true)", "start(crash=true, usage=false)"), starts())
        }

    @Test
    fun turningBothOffStopsPurgesAndDeletesTheInstallId() =
        runTest {
            started()
            core.settings.setUsageDiagnostics(false, null)
            core.settings.setCrashReports(false, null)
            assertEquals("stop", bridge.calls.last(), "stop closes the SDK and deletes queued events")
            assertFalse(fs.exists(idFile))
        }

    @Test
    fun theInstallIdStaysTheSameWhileOnAndIsNewAfterwards() =
        runTest {
            startedWithBothOff()
            core.settings.setCrashReports(true, now)
            val first = fs.read(idFile) { readUtf8() }
            core.settings.setUsageDiagnostics(true, now)
            assertEquals(first, fs.read(idFile) { readUtf8() })
            assertEquals(first, bridge.lastConfig?.installId)
            core.settings.setCrashReports(false, null)
            core.settings.setUsageDiagnostics(false, null)
            core.settings.setCrashReports(true, now)
            assertNotEquals(first, fs.read(idFile) { readUtf8() })
        }

    @Test
    fun aSavedChoiceIsAppliedOnTheNextLaunch() =
        runTest {
            started()
            core.settings.setUsageDiagnostics(false, null)
            core.close()
            val again = AppCore(platform.services)
            try {
                bridge.calls.clear()
                assertTrue(again.start() !is StartupState.MigrationFailed)
                assertEquals(listOf("start(crash=true, usage=false)"), starts())
            } finally {
                again.close()
            }
        }

    // Phase 10 -----------------------------------------------------------------------------------

    /** T145: an install ID that can't be written never stops the library opening; capture stays off. */
    @Test
    fun anInstallIdThatCantBeWrittenLeavesDiagnosticsOffAndTheAppOpen() =
        runTest {
            started()
            core.settings.setCrashReports(true, now)
            core.close()
            fs.delete(idFile)
            bridge.calls.clear()
            val full =
                TestPlatformServices(
                    root = platform.root,
                    fileSystem = FullDiskFileSystem(fs, failInside = "/diagnostics/"),
                    diagnostics = bridge,
                )
            val again = AppCore(full.services)
            try {
                assertIs<StartupState.Ready>(again.start())
                assertEquals(emptyList(), bridge.calls.filter { it.startsWith("start") })
            } finally {
                again.close()
            }
        }

    /** T144: turning a setting off stops capture even if saving the choice fails. */
    @Test
    fun turningOffStopsCaptureEvenWhenTheSaveFails() =
        runTest {
            var failSettingWrites = false
            val faulty =
                TestPlatformServices(
                    root = platform.root,
                    diagnostics = bridge,
                    drivers =
                        FaultyDriverFactory(testDriverFactory(), pathMarker = "library", failWrite = { sql, _ ->
                            failSettingWrites && sql.contains("setting")
                        }),
                )
            val c = AppCore(faulty.services)
            try {
                assertTrue(c.start() !is StartupState.MigrationFailed)
                // Crash reports on (the default), usage off: turning crash reports off then stops all capture.
                c.settings.setUsageDiagnostics(false, null)
                failSettingWrites = true
                runCatching { c.settings.setCrashReports(false, null) }
                assertEquals("stop", bridge.calls.last())
            } finally {
                c.close()
            }
        }

    /** T145: erase always stops the SDK, even from a core that never started it. */
    @Test
    fun eraseAlwaysStopsDiagnostics() =
        runTest {
            started()
            core.eraseAll()
            assertEquals("stop", bridge.calls.last())
        }
}
