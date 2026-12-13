package app.metime.android.screenshots

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.DarkMode
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.LayoutDirection
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.then
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.metime.android.insights.InsightsEmptyState
import app.metime.android.library.LibraryEmptyState
import app.metime.android.playlists.PlaylistsEmptyState
import app.metime.android.settings.SettingsActions
import app.metime.android.settings.SettingsScreen
import app.metime.android.settings.SettingsState
import app.metime.android.shell.LowStorageBanner
import app.metime.android.shell.MigrationFailedScreen
import app.metime.android.shell.RepairNeedsSpaceScreen
import app.metime.android.shell.RepairProgressScreen
import app.metime.android.shell.UnexpectedErrorScreen
import app.metime.android.theme.MeTimeTheme
import app.metime.core.StartupProgress
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * T054: every screen in light, dark, font scale 2.0, right-to-left, and at phone and tablet
 * widths. Baselines are under `src/test/screenshots/`; `./gradlew verifyRoborazziDebug` fails on
 * any visual change until it is re-recorded and reviewed.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShellScreenshotTest(
    private val variant: Variant,
) {
    data class Variant(
        val name: String,
        val size: DpSize,
        val dark: Boolean = false,
        val fontScale: Float = 1f,
        val rtl: Boolean = false,
    ) {
        override fun toString() = name
    }

    @get:Rule
    val compose = createComposeRule()

    private fun capture(
        screen: String,
        content: @Composable () -> Unit,
    ) {
        compose.setContent {
            val config =
                DeviceConfigurationOverride.ForcedSize(variant.size) then
                    DeviceConfigurationOverride.FontScale(variant.fontScale) then
                    DeviceConfigurationOverride.LayoutDirection(
                        if (variant.rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
                    ) then
                    DeviceConfigurationOverride.DarkMode(variant.dark)
            DeviceConfigurationOverride(config) {
                MeTimeTheme {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content() }
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("src/test/screenshots/${screen}_${variant.name}.png")
    }

    @Test
    fun library() = capture("library") { LibraryEmptyState() }

    @Test
    fun libraryWithLowStorage() =
        capture("library_low_storage") {
            Column {
                LowStorageBanner(onDismiss = {})
                LibraryEmptyState()
            }
        }

    @Test
    fun playlists() = capture("playlists") { PlaylistsEmptyState() }

    @Test
    fun insights() = capture("insights") { InsightsEmptyState() }

    @Test
    fun settings() =
        capture("settings") {
            SettingsScreen(
                SettingsState(storageBytes = 48_300_000, storageFinal = true, version = "0.1.0", build = "1"),
                NoActions,
            )
        }

    private object NoActions : SettingsActions {
        override fun setOpenInSourceApp(enabled: Boolean) = Unit

        override fun setAutoPlayNext(enabled: Boolean) = Unit

        override fun setCrashReports(
            enabled: Boolean,
            consentedAtMillis: Long?,
        ) = Unit

        override fun setUsageDiagnostics(
            enabled: Boolean,
            consentedAtMillis: Long?,
        ) = Unit

        override fun export() = Unit

        override fun erase() = Unit

        override fun openLicenses() = Unit
    }

    @Test
    fun repairing() =
        capture("repairing") {
            RepairProgressScreen(StartupProgress(rowsProcessed = 1_200, totalRowsEstimate = 4_000))
        }

    @Test
    fun migrationFailed() = capture("migration_failed") { MigrationFailedScreen(onExport = {}) }

    @Test
    fun couldNotStart() = capture("could_not_start") { UnexpectedErrorScreen(onTryAgain = {}) }

    @Test
    fun needsSpace() =
        capture("needs_space") { RepairNeedsSpaceScreen(neededBytes = 120L * 1024 * 1024, onTryAgain = {}) }

    companion object {
        private val PHONE = DpSize(411.dp, 891.dp)
        private val TABLET = DpSize(1280.dp, 800.dp)

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun variants() =
            listOf(
                Variant("phone_light", PHONE),
                Variant("phone_dark", PHONE, dark = true),
                Variant("phone_font2", PHONE, fontScale = 2f),
                Variant("phone_rtl", PHONE, rtl = true),
                Variant("tablet_light", TABLET),
                Variant("tablet_dark", TABLET, dark = true),
            ).map { arrayOf<Any>(it) }
    }
}
