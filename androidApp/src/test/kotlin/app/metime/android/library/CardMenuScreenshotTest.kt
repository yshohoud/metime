package app.metime.android.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.test.core.app.ApplicationProvider
import app.metime.android.R
import app.metime.android.screenshots.ShellScreenshotTest
import app.metime.android.theme.MeTimeTheme
import app.metime.core.feed.FeedAvailability
import app.metime.core.feed.FeedCursor
import app.metime.core.feed.FeedItem
import app.metime.core.feed.Progress
import app.metime.core.feed.SavedAgo
import app.metime.core.feed.SourceCatalog
import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.ItemState
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * Feature 004 T029 (FR-040, SC-008): the card menu for an unread and a finished item in light, dark,
 * font scale 2.0, right-to-left and on a tablet. Baselines are under `src/test/screenshots/`.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CardMenuScreenshotTest(
    private val variant: ShellScreenshotTest.Variant,
) {
    @get:Rule
    val compose = createComposeRule()

    private val res = ApplicationProvider.getApplicationContext<android.app.Application>().resources
    private val labels =
        CardMenuLabels(
            res.getString(R.string.mark_finished),
            res.getString(R.string.mark_not_finished),
            res.getString(R.string.delete_item),
        )

    private fun item(state: ItemState) =
        FeedItem(
            id = "item-$state",
            title = "How to brew pour-over coffee",
            kind = ItemKind.Article,
            source = SourceCatalog.lookup("web", ItemKind.Article),
            pictureAddress = null,
            length = null,
            progress = Progress.None,
            savedAt = 0,
            savedAgo = SavedAgo.JustNow,
            hasNotes = false,
            availability = FeedAvailability.Available,
            cursor = FeedCursor(0, "item"),
            state = state,
        )

    /** The menu's items on a menu surface: the real menu is a popup, which a root capture can't place. */
    @Composable
    private fun Menu(state: ItemState) {
        Surface(
            shape = MaterialTheme.shapes.extraSmall,
            color = MaterialTheme.colorScheme.surfaceContainer,
            shadowElevation = 3.dp,
        ) {
            Column {
                for (action in cardMenuActions(item(state), labels, { _, _ -> }, {})) {
                    DropdownMenuItem(
                        text = { Text(action.label) },
                        leadingIcon = { Icon(action.icon, contentDescription = null) },
                        onClick = {},
                    )
                }
            }
        }
    }

    @Test
    fun cardMenus() {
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
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                            Menu(ItemState.Unplayed)
                            Menu(ItemState.Finished)
                        }
                    }
                }
            }
        }
        compose.onRoot().captureRoboImage("src/test/screenshots/card_menu_${variant.name}.png")
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun variants() = ShellScreenshotTest.variants()
    }
}
