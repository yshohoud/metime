package app.metime.android.player

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Forward30
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DarkMode
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.then
import androidx.compose.ui.unit.dp
import app.metime.android.theme.MeTimeTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * The back button shows how far it goes, as the forward button's "30" does. Material has no
 * 15-second icon, so the number is drawn on the replay arrow. TalkBack reads the button's label
 * ("Back 15 seconds") only, not the number again. Shown at the player's size beside the forward
 * button, in light, dark and at font scale 2.0 (the number stays inside the arrow).
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SkipBackIconTest(
    private val variant: String,
) {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theBackButtonShowsFifteen() {
        val dark = variant == "dark"
        compose.setContent {
            val config =
                DeviceConfigurationOverride.FontScale(if (variant == "font2") 2f else 1f) then
                    DeviceConfigurationOverride.DarkMode(dark)
            DeviceConfigurationOverride(config) {
                MeTimeTheme(dark = dark) {
                    Surface(color = MaterialTheme.colorScheme.background) {
                        Row {
                            IconButton(onClick = {}) { SkipBackIcon(36.dp) }
                            IconButton(onClick = {}) { Icon(Icons.Filled.Forward30, null, Modifier.size(36.dp)) }
                        }
                    }
                }
            }
        }
        val button =
            compose.onNode(
                hasClickAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentDescription),
            )
        assertEquals(
            listOf("Back 15 seconds"),
            button.fetchSemanticsNode().config[SemanticsProperties.ContentDescription],
        )
        compose
            .onNodeWithText("15", useUnmergedTree = true)
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.HideFromAccessibility))
        compose.onRoot().captureRoboImage("src/test/screenshots/player_skip_buttons_$variant.png")
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun variants() = listOf("light", "dark", "font2")
    }
}
