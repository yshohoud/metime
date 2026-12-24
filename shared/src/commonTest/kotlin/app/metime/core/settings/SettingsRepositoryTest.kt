package app.metime.core.settings

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.fakes.TestPlatformServices
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/** T015: settings registry defaults, consent rule and persistence (data-model.md settings registry). */
class SettingsRepositoryTest {
    private val platform = TestPlatformServices()
    private var core = AppCore(platform.services)

    @AfterTest
    fun tearDown() = core.close()

    private suspend fun started(): SettingsRepository {
        assertIs<StartupState.Ready>(core.start())
        return core.settings
    }

    private suspend fun restart(): SettingsRepository {
        core.close()
        core = AppCore(platform.services)
        return started()
    }

    /** Constitution III v2.0: crash reports and usage diagnostics are on by default (opt-out). */
    @Test
    fun crashReportsAndUsageDiagnosticsAreOnByDefault() =
        runTest {
            val settings = started().current.value
            assertTrue(settings.crashReports.enabled)
            assertNull(settings.crashReports.consentedAt)
            assertTrue(settings.usageDiagnostics.enabled)
            assertNull(settings.usageDiagnostics.consentedAt)
        }

    @Test
    fun turningOffIsRememberedAcrossRestarts() =
        runTest {
            started().setCrashReports(enabled = false, consentedAt = null)
            val reloaded = restart().current.value
            assertFalse(reloaded.crashReports.enabled)
            assertTrue(reloaded.usageDiagnostics.enabled)
        }

    @Test
    fun everyRegistryKeyHasADefault() =
        runTest {
            started()
            assertEquals(
                setOf(
                    SettingKeys.CRASH_REPORTS,
                    SettingKeys.USAGE_DIAGNOSTICS,
                    SettingKeys.LAST_AREA,
                    SettingKeys.YOUTUBE_NOTICE,
                    SettingKeys.OPEN_IN_SOURCE_APP,
                    SettingKeys.AUTO_PLAY_NEXT,
                    SettingKeys.MUSIC_COVERS_ONLINE,
                ),
                SettingsRegistry.keys,
            )
            assertNull(SettingsRegistry.default(SettingKeys.LAST_AREA))
            assertNull(SettingsRegistry.default(SettingKeys.YOUTUBE_NOTICE), "not accepted until the user does")
            assertEquals("""{"enabled":true}""", SettingsRegistry.default(SettingKeys.CRASH_REPORTS))
        }

    @Test
    fun enablingWithoutConsentTimeFails() =
        runTest {
            val repository = started()
            assertFailsWith<IllegalArgumentException> { repository.setCrashReports(enabled = true, consentedAt = null) }
            assertFailsWith<IllegalArgumentException> {
                repository.setUsageDiagnostics(
                    enabled = true,
                    consentedAt = null,
                )
            }
            // Still the default: on.
            assertTrue(repository.current.value.crashReports.enabled)
        }

    @Test
    fun writeIsPersistedBeforeEmitting() =
        runTest {
            val repository = started()
            val consent = platform.clock.now()
            repository.setCrashReports(enabled = true, consentedAt = consent)
            // The emitted value must already be on disk: a fresh reader sees it.
            assertTrue(repository.current.value.crashReports.enabled)
            val stored =
                core.connection.database.settingQueries
                    .get(SettingKeys.CRASH_REPORTS)
                    .executeAsOne()
            assertEquals("""{"enabled":true,"consented_at":${consent.toEpochMilliseconds()}}""", stored.value_)
            assertEquals(platform.clock.current.toEpochMilliseconds() >= stored.updated_at, true)
        }

    @Test
    fun valuesSurviveRestart() =
        runTest {
            val consent = platform.clock.now()
            started().setCrashReports(enabled = false, consentedAt = null)
            restart().setUsageDiagnostics(enabled = true, consentedAt = consent)
            platform.clock.advance(5.minutes)
            val reloaded = restart().current.value
            assertTrue(reloaded.usageDiagnostics.enabled)
            assertEquals(consent, reloaded.usageDiagnostics.consentedAt)
            assertFalse(reloaded.crashReports.enabled)
        }

    @Test
    fun unknownKeysAreKept() =
        runTest {
            started()
            core.connection.database.settingQueries
                .upsert("future.feature", """{"x":1}""", 1L)
            restart().setCrashReports(enabled = false, consentedAt = null)
            assertEquals(
                """{"x":1}""",
                core.connection.database.settingQueries
                    .get("future.feature")
                    .executeAsOne()
                    .value_,
            )
        }

    /**
     * T125: a stored value that can't be read, or says on without a consent time, is off: it may
     * be a damaged opt-out, which must never turn back on. Only a missing value gets the default.
     */
    @Test
    fun consentFailsClosed() =
        runTest {
            started()
            listOf(
                """{"enabled":true}""",
                """{"enabled":true,"consented_at":null}""",
                "garbage",
                """{"enabled":"yes"}""",
            ).forEach { stored ->
                core.connection.database.settingQueries
                    .upsert(SettingKeys.CRASH_REPORTS, stored, 1L)
                assertFalse(
                    restart()
                        .current.value.crashReports.enabled,
                    "stored $stored must read as off",
                )
            }
        }

    @Test
    fun unknownFieldsInAConsentValueSurviveARewrite() =
        runTest {
            started()
            core.connection.database.settingQueries.upsert(
                SettingKeys.USAGE_DIAGNOSTICS,
                """{"enabled":false,"region":"eu"}""",
                1L,
            )
            restart().setUsageDiagnostics(enabled = true, consentedAt = platform.clock.now())
            val stored =
                core.connection.database.settingQueries
                    .get(SettingKeys.USAGE_DIAGNOSTICS)
                    .executeAsOne()
                    .value_
            assertTrue(stored.contains("\"region\":\"eu\""), stored)
            assertTrue(stored.contains("\"enabled\":true"), stored)
        }
}
