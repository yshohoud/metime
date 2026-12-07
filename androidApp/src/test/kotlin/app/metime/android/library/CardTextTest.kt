package app.metime.android.library

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.metime.android.R
import app.metime.core.feed.SourceIcon
import app.metime.core.library.model.ItemKind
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
    fun aYouTubePlaylistIsCalledThatNotALink() {
        val res = ApplicationProvider.getApplicationContext<android.app.Application>().resources
        assertEquals("YouTube Playlist", CardText.kind(res, ItemKind.Playlist))
        assertEquals(R.drawable.icon_source_generic_video, CardText.kindIcon(ItemKind.Playlist))
    }
}
