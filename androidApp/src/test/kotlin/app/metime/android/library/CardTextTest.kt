package app.metime.android.library

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.metime.android.R
import app.metime.core.feed.FeedAvailability
import app.metime.core.feed.FeedCursor
import app.metime.core.feed.FeedItem
import app.metime.core.feed.Progress
import app.metime.core.feed.SavedAgo
import app.metime.core.feed.SourceCatalog
import app.metime.core.feed.SourceIcon
import app.metime.core.library.model.ItemKind
import app.metime.core.music.AlbumSummary
import app.metime.core.music.ArtistKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Every source icon the core can hand out has a name and a glyph (no crash on a new one); kind names. */
@RunWith(AndroidJUnit4::class)
class CardTextTest {
    @Test
    fun everySourceIconHasANameAndADrawable() {
        val res = ApplicationProvider.getApplicationContext<android.app.Application>().resources
        SourceIcon.entries.forEach { icon ->
            assertTrue(icon.name, CardText.source(res, icon).isNotBlank())
            assertTrue(icon.name, CardText.sourceIcon(icon) != 0)
        }
    }

    @Test
    fun anAlbumsCardSaysWhetherItIsMusicOrOtherAudio() {
        val res = ApplicationProvider.getApplicationContext<android.app.Application>().resources

        fun album(music: Boolean) =
            FeedItem(
                id = "album",
                title = "Quiet Hours",
                kind = ItemKind.Album,
                source = SourceCatalog.lookup("your_files", ItemKind.Album),
                pictureAddress = null,
                length = null,
                progress = Progress.None,
                savedAt = 0,
                savedAgo = SavedAgo.JustNow,
                hasNotes = false,
                availability = FeedAvailability.Available,
                cursor = FeedCursor(0, "album"),
                album = AlbumSummary(2, "The Fixtures", ArtistKind.Tag, 1987, false, 0, isMusic = music),
            )
        assertEquals(R.drawable.icon_source_music, CardText.cardIcon(album(music = true)))
        assertEquals(R.drawable.icon_source_audio, CardText.cardIcon(album(music = false)))
        assertTrue(CardText.label(res, album(music = true)).startsWith("Quiet Hours, Music album, "))
        assertTrue(CardText.label(res, album(music = false)).startsWith("Quiet Hours, Audio, "))
    }

    @Test
    fun aYouTubePlaylistIsCalledThatNotALink() {
        val res = ApplicationProvider.getApplicationContext<android.app.Application>().resources
        assertEquals("YouTube Playlist", CardText.kind(res, ItemKind.Playlist))
        assertEquals(R.drawable.icon_source_generic_video, CardText.kindIcon(ItemKind.Playlist))
    }
}
