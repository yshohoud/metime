package app.metime.android.library

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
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
import androidx.test.core.app.ApplicationProvider
import app.metime.android.R
import app.metime.android.screenshots.ShellScreenshotTest
import app.metime.android.theme.MeTimeTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * Feature 003 T095 (SC-008): the card's Delete menu and the Undo Snackbar in light, dark, font
 * scale 2.0, right-to-left and on a tablet. Baselines are under `src/test/screenshots/`.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DeleteUiScreenshotTest(
    private val variant: ShellScreenshotTest.Variant,
) {
    @get:Rule
    val compose = createComposeRule()

    private val res = ApplicationProvider.getApplicationContext<android.app.Application>().resources

    @Test
    fun deleteMenuAndUndo() {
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
                        Box(Modifier.fillMaxSize()) {
                            // The menu's item on a menu surface: the real menu is a popup window,
                            // which a root capture can't place correctly.
                            Surface(
                                Modifier.align(Alignment.TopStart).padding(16.dp),
                                shape = MaterialTheme.shapes.extraSmall,
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                shadowElevation = 3.dp,
                            ) {
                                DropdownMenuItem(
                                    text = { Text(res.getString(R.string.delete_item)) },
                                    leadingIcon = { Icon(Icons.Outlined.Delete, contentDescription = null) },
                                    onClick = {},
                                )
                            }
                            Snackbar(
                                modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
                                action = { TextButton(onClick = {}) { Text(res.getString(R.string.undo)) } },
                            ) { Text(res.getString(R.string.item_deleted, "How to brew pour-over coffee")) }
                        }
                    }
                }
            }
        }
        compose.onRoot().captureRoboImage("src/test/screenshots/delete_undo_${variant.name}.png")
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun variants() = ShellScreenshotTest.variants()
    }
}
