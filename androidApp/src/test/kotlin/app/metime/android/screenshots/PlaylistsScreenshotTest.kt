package app.metime.android.screenshots

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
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
import app.metime.android.playlists.EntryActions
import app.metime.android.playlists.EntryRow
import app.metime.android.playlists.PlaylistBarContent
import app.metime.android.playlists.PlaylistRow
import app.metime.android.theme.MeTimeTheme
import app.metime.android.theme.Tokens
import app.metime.core.feed.FeedAvailability
import app.metime.core.feed.FeedCursor
import app.metime.core.feed.FeedItem
import app.metime.core.feed.ItemLength
import app.metime.core.feed.Progress
import app.metime.core.feed.SavedAgo
import app.metime.core.feed.SourceCatalog
import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.ItemState
import app.metime.core.playlists.EntryTarget
import app.metime.core.playlists.PlayStep
import app.metime.core.playlists.PlayThrough
import app.metime.core.playlists.PlaylistEntryInfo
import app.metime.core.playlists.PlaylistSummary
import app.metime.core.playlists.PlaylistTarget
import app.metime.core.playlists.PlaysAs
import app.metime.core.shows.Episode
import app.metime.core.shows.MediaKind
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * T024 (feature 006): playlist rows (with and without a total length), entries (an episode, a
 * finished video, the one playing, a long title) and the play bar, plain and waiting for Next, in
 * light, dark, font scale 2.0, right-to-left and on a tablet. Baselines are under `src/test/screenshots/`.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlaylistsScreenshotTest(
    private val variant: ShellScreenshotTest.Variant,
) {
    @get:Rule
    val compose = createComposeRule()

    private val now = 1_764_000_000_000L

    private val playlists =
        listOf(
            PlaylistSummary("p1", "Commute", 12, 4_800, null, now, hasResumePlace = true, allFinished = false),
            PlaylistSummary("p2", "Sunday morning long reads and slow listening", 3, null, null, now, false, false),
            PlaylistSummary("p3", "Done", 2, 1_200, null, now, hasResumePlace = false, allFinished = true),
        )

    private fun item(
        n: Int,
        title: String,
        kind: ItemKind,
        source: String,
        seconds: Long,
    ) = FeedItem(
        id = "item-$n",
        title = title,
        kind = kind,
        source = SourceCatalog.lookup(source, kind),
        pictureAddress = null,
        length = ItemLength.Duration(seconds),
        progress = Progress.None,
        savedAt = now,
        savedAgo = SavedAgo.JustNow,
        hasNotes = false,
        availability = FeedAvailability.Available,
        cursor = FeedCursor(now, "item-$n"),
    )

    private val episode =
        Episode(
            id = "ep-1",
            showId = "show-1",
            title = "Episode 214: The economics of attention",
            summary = null,
            publishedAt = now,
            durationSeconds = 2_700,
            media = MediaKind.AUDIO,
            webUrl = null,
            artworkUrl = null,
            state = ItemState.Unplayed,
            progressSeconds = 0,
            isNew = false,
            inFeed = true,
            contentIsFull = false,
            hasContent = false,
        )

    private val entries =
        listOf(
            PlaylistEntryInfo(
                "e1",
                0,
                EntryTarget.Episode(episode, "Morning Coffee Chats", null),
                false,
                PlaysAs.LISTEN,
            ),
            PlaylistEntryInfo(
                "e2",
                1,
                EntryTarget.Item(item(2, "A walk through the market", ItemKind.Video, "youtube", 754)),
                true,
                PlaysAs.WATCH,
            ),
            PlaylistEntryInfo(
                "e3",
                2,
                EntryTarget.Item(
                    item(
                        3,
                        "Why the slowest kitchens make the best bread, and what that says about us",
                        ItemKind.Video,
                        "youtube",
                        3_725,
                    ),
                ),
                false,
                PlaysAs.WATCH,
            ),
        )

    private val playing =
        PlayThrough("p1", "Commute", "e3", 2, 12, fromBeginning = false, step = PlayStep.Watch("item-3"))

    private val waiting =
        playing.copy(step = PlayStep.OpenAndWait(PlaylistTarget.Item("item-3")), handedOff = true)

    @Test
    fun playlistsEntriesAndBar() {
        val actions = EntryActions(playFrom = {}, moveThen = { _, _, _ -> }, remove = {})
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
                        Column(verticalArrangement = Arrangement.spacedBy(Tokens.Spacing.s)) {
                            for (playlist in playlists) PlaylistRow(playlist, onOpen = {}, onRename = {}, onDelete = {})
                            HorizontalDivider()
                            entries.forEachIndexed { index, entry ->
                                EntryRow(
                                    entry = entry,
                                    index = index,
                                    count = entries.size,
                                    isPlaying = entry.id == "e3",
                                    actions = actions,
                                    last = entries.lastIndex,
                                    modifier = Modifier,
                                    dragHandle = Modifier,
                                )
                            }
                            HorizontalDivider()
                            PlaylistBarContent(playing, onOpen = {}, onPrevious = {}, onNext = {}, onStop = {})
                            PlaylistBarContent(waiting, onOpen = {}, onPrevious = {}, onNext = {}, onStop = {})
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("src/test/screenshots/playlist_rows_${variant.name}.png")
    }

    companion object {
        private val CANVAS_HEIGHT = 2_400.dp

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun variants() = ShellScreenshotTest.variants()
    }
}
