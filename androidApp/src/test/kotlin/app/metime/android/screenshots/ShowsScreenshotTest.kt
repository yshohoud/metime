package app.metime.android.screenshots

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.metime.android.library.LibraryCard
import app.metime.android.shows.EpisodeRow
import app.metime.android.theme.MeTimeTheme
import app.metime.android.theme.Tokens
import app.metime.core.AppCore
import app.metime.core.feed.FeedAvailability
import app.metime.core.feed.FeedCursor
import app.metime.core.feed.FeedItem
import app.metime.core.feed.Progress
import app.metime.core.feed.SavedAgo
import app.metime.core.feed.SourceCatalog
import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.ItemState
import app.metime.core.platform.androidPlatformServices
import app.metime.core.shows.Episode
import app.metime.core.shows.MediaKind
import app.metime.core.shows.ShowSummary
import app.metime.core.shows.ShowType
import coil3.ImageLoader
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * T092 (feature 005): show cards (a podcast with new episodes, a blog, one wanting sign-in, one not
 * read yet) and episode rows in each state, in light, dark, font scale 2.0, right-to-left and on a
 * tablet. Baselines are under `src/test/screenshots/`.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShowsScreenshotTest(
    private val variant: ShellScreenshotTest.Variant,
) {
    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val core = AppCore(androidPlatformServices(context, "test", "1"))
    private val pictures = ImageLoader(context)
    private val now = 1_764_000_000_000L

    private fun card(
        n: Int,
        title: String,
        show: ShowSummary,
    ) = FeedItem(
        id = "show-$n",
        title = title,
        kind = ItemKind.Show,
        source = SourceCatalog.lookup("rss", ItemKind.Show),
        pictureAddress = null,
        length = null,
        progress = Progress.None,
        savedAt = now - n * HOUR,
        savedAgo = SavedAgo.JustNow,
        hasNotes = false,
        availability = FeedAvailability.Available,
        cursor = FeedCursor(now - n * HOUR, "show-$n"),
        show = show,
    )

    private val cards =
        listOf(
            card(0, "Morning Coffee Chats", ShowSummary(ShowType.PODCAST, 214, 3, false, false)),
            card(1, "Notes from a small garden", ShowSummary(ShowType.BLOG, 48, 0, false, false)),
            card(2, "Members' Mornings", ShowSummary(ShowType.PODCAST, 12, 0, true, false, hasCredentials = true)),
            card(3, "example.com/feed", ShowSummary(ShowType.PENDING, 0, 0, false, true)),
        )

    private fun episode(
        n: Int,
        title: String,
        media: MediaKind?,
        state: ItemState = ItemState.Unplayed,
        progress: Long = 0,
        isNew: Boolean = false,
        inFeed: Boolean = true,
    ) = Episode(
        id = "ep-$n",
        showId = "show-0",
        title = title,
        summary = "What this one is about, in a sentence or two from the feed's description.",
        publishedAt = now - n * DAY,
        durationSeconds = if (media == null) null else 2_700,
        media = media,
        webUrl = "https://example.com/$n",
        artworkUrl = null,
        state = state,
        progressSeconds = progress,
        isNew = isNew,
        inFeed = inFeed,
        contentIsFull = media == null,
        hasContent = true,
    )

    private val episodes =
        listOf(
            episode(0, "Episode 214: The economics of attention", MediaKind.AUDIO, isNew = true),
            episode(1, "Episode 213: Slow mornings", MediaKind.AUDIO, ItemState.InProgress, progress = 1_500),
            episode(2, "Episode 212: A walk through the market", MediaKind.VIDEO, ItemState.Finished),
            episode(3, "Episode 150: Kept from long ago", MediaKind.AUDIO, inFeed = false),
            episode(4, "A file this app can't play", MediaKind.OTHER),
        )

    @Test
    fun cardsAndEpisodes() {
        compose.setContent {
            val config =
                DeviceConfigurationOverride.ForcedSize(DpSize(variant.size.width, CANVAS_HEIGHT)) then
                    DeviceConfigurationOverride.FontScale(variant.fontScale) then
                    DeviceConfigurationOverride.LayoutDirection(
                        if (variant.rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
                    ) then
                    DeviceConfigurationOverride.DarkMode(variant.dark)
            DeviceConfigurationOverride(config) {
                MeTimeTheme(dark = variant.dark) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        Column(verticalArrangement = Arrangement.spacedBy(Tokens.Spacing.m)) {
                            for (item in cards) {
                                LibraryCard(
                                    item,
                                    pictures,
                                    core.cardColors,
                                    now,
                                    onUnavailable = {},
                                    modifier = Modifier.padding(horizontal = Tokens.Spacing.m),
                                )
                            }
                            HorizontalDivider()
                            for (episode in episodes) {
                                EpisodeRow(episode, isBlog = false, onPlay = {}, onFinished = {}, onNotes = null)
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("src/test/screenshots/shows_${variant.name}.png")
    }

    companion object {
        private val CANVAS_HEIGHT = 3_400.dp
        private const val HOUR = 3_600_000L
        private const val DAY = 24 * HOUR

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun variants() = ShellScreenshotTest.variants()
    }
}
