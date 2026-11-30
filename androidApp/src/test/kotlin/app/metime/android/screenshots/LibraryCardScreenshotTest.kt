package app.metime.android.screenshots

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.DarkMode
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.LayoutDirection
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.then
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.metime.android.library.LibraryCard
import app.metime.android.library.LibraryColumns
import app.metime.android.theme.MeTimeTheme
import app.metime.android.theme.Tokens
import app.metime.core.AppCore
import app.metime.core.feed.FeedAvailability
import app.metime.core.feed.FeedCursor
import app.metime.core.feed.FeedItem
import app.metime.core.feed.ItemLength
import app.metime.core.feed.Progress
import app.metime.core.feed.SavedAgo
import app.metime.core.feed.SourceCatalog
import app.metime.core.feed.UnavailableReason
import app.metime.core.library.model.ItemKind
import app.metime.core.platform.androidPlatformServices
import coil3.ImageLoader
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * T040, T043: Library cards of every kind and state (placeholder pictures, so the images are
 * stable), in light, dark, font scale 2.0, right-to-left, and at phone and tablet widths, where
 * the grid shows one column and several (FR-016). Baselines are under `src/test/screenshots/`.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LibraryCardScreenshotTest(
    private val variant: ShellScreenshotTest.Variant,
) {
    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val core = AppCore(androidPlatformServices(context, "test", "1"))
    private val pictures = ImageLoader(context)
    private val now = 1_764_000_000_000L

    private fun item(
        n: Int,
        title: String,
        kind: ItemKind,
        source: String,
        length: ItemLength?,
        progress: Progress = Progress.None,
        ago: Long = 0,
    ) = FeedItem(
        id = "item-$n",
        title = title,
        kind = kind,
        source = SourceCatalog.lookup(source, kind),
        pictureAddress = null,
        length = length,
        progress = progress,
        savedAt = now - ago,
        savedAgo = SavedAgo.JustNow,
        hasNotes = false,
        availability = FeedAvailability.Available,
        cursor = FeedCursor(now - ago, "item-$n"),
    )

    private val items =
        listOf(
            item(
                0,
                "How to brew pour-over coffee",
                ItemKind.Video,
                "youtube",
                ItemLength.Duration(754),
                Progress.Partial(0.4),
            ).copy(savedAt = now - 2 * MINUTE, hasNotes = true),
            item(
                1,
                "Episode 214: The economics of attention",
                ItemKind.PodcastEpisode,
                "podcast",
                ItemLength.Duration(3_725),
            ).copy(progress = Progress.Finished, savedAt = now - 3 * HOUR),
            item(2, "Why cities are planting tiny forests", ItemKind.Article, "web", ItemLength.ReadingTime(6))
                .copy(savedAt = now - 2 * DAY),
            item(3, "كيف تبدأ الزراعة المنزلية في مساحة صغيرة", ItemKind.Link, "threads", null, Progress.Partial(null))
                .copy(savedAt = now - 20 * DAY),
            item(4, "Holiday clip from the beach", ItemKind.LocalMedia, "local_folder", ItemLength.Duration(42))
                .copy(availability = FeedAvailability.Unavailable(UnavailableReason.FILE_MISSING)),
            item(5, LONG_TITLE, ItemKind.Unknown("hologram"), "future", null).copy(savedAt = now - 6 * DAY),
        )

    private fun show() {
        compose.setContent {
            val config =
                // Tall enough for every card, so each kind and state is in the image.
                DeviceConfigurationOverride.ForcedSize(DpSize(variant.size.width, CANVAS_HEIGHT)) then
                    DeviceConfigurationOverride.FontScale(variant.fontScale) then
                    DeviceConfigurationOverride.LayoutDirection(
                        if (variant.rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
                    ) then
                    DeviceConfigurationOverride.DarkMode(variant.dark)
            DeviceConfigurationOverride(config) {
                MeTimeTheme(dark = variant.dark) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        LazyVerticalGrid(
                            columns = LibraryColumns,
                            contentPadding = PaddingValues(Tokens.Spacing.m),
                            horizontalArrangement = Arrangement.spacedBy(Tokens.Spacing.m),
                            verticalArrangement = Arrangement.spacedBy(Tokens.Spacing.m),
                        ) {
                            itemsIndexed(items, key = { _, card -> card.id }) { _, item ->
                                LibraryCard(
                                    item,
                                    pictures,
                                    core.cardColors,
                                    now,
                                    onUnavailable = {},
                                    modifier = Modifier.testTag(item.id),
                                )
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun cards() {
        show()
        compose.onRoot().captureRoboImage("src/test/screenshots/library_cards_${variant.name}.png")
    }

    /** FR-016: one column on phones, several on tablets. */
    @Test
    fun columnsFollowTheWidth() {
        show()
        val first = compose.onNodeWithTag("item-0").fetchSemanticsNode().boundsInRoot
        val second = compose.onNodeWithTag("item-1").fetchSemanticsNode().boundsInRoot
        if (variant.size.width >= TABLET_WIDTH) {
            assertEquals("side by side on a tablet", first.top, second.top, 1f)
        } else {
            assertTrue("one column on a phone", second.top > first.bottom)
        }
    }

    companion object {
        private val TABLET_WIDTH = 800.dp
        private val CANVAS_HEIGHT = 3_000.dp
        private const val MINUTE = 60_000L
        private const val HOUR = 60 * MINUTE
        private const val DAY = 24 * HOUR
        private const val LONG_TITLE =
            "A saved thing from a newer version of MeTime with a title long enough " +
                "to wrap onto a third line and then end"

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun variants() = ShellScreenshotTest.variants()
    }
}
