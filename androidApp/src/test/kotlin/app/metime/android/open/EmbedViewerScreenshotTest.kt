package app.metime.android.open

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import app.metime.android.screenshots.ShellScreenshotTest
import app.metime.android.theme.MeTimeTheme
import app.metime.core.open.Fallback
import app.metime.core.open.PlayerErrorKind
import app.metime.core.open.sources.YouTubeProfile
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * Feature 004 T057, T074 (FR-007, FR-026, FR-032, SC-008): the embed viewer's notice, the post's
 * help, the can't-play message and controls in light, dark, font scale 2.0, right-to-left and on a
 * tablet. The player itself is a web view, which a screenshot test can't render; its place is
 * checked by YouTubeViewerTest.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EmbedViewerScreenshotTest(
    private val variant: ShellScreenshotTest.Variant,
) {
    @get:Rule
    val compose = createComposeRule()

    private val actions = EmbedViewerActions({}, {}, {}, {}, {}, {}, {}, "YouTube")

    @Test
    fun noticeCantShowAndControls() {
        compose.setContent {
            val config =
                DeviceConfigurationOverride.ForcedSize(DpSize(variant.size.width, variant.size.height)) then
                    DeviceConfigurationOverride.FontScale(variant.fontScale) then
                    DeviceConfigurationOverride.LayoutDirection(
                        if (variant.rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
                    ) then
                    DeviceConfigurationOverride.DarkMode(variant.dark)
            DeviceConfigurationOverride(config) {
                MeTimeTheme(dark = variant.dark) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        Column {
                            Controls(EmbedViewerState(), actions)
                            Notice(YouTubeProfile.NOTICE) {}
                            CantShow(
                                PlayerErrorKind.NETWORK,
                                listOf(Fallback.TRY_AGAIN, Fallback.OPEN_IN_APP_BROWSER),
                                actions,
                            )
                        }
                    }
                }
            }
        }
        compose.onRoot().captureRoboImage("src/test/screenshots/embed_viewer_${variant.name}.png")
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun variants() = ShellScreenshotTest.variants()
    }
}
