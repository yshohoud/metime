package app.metime.core.feed

import app.metime.core.library.model.ItemKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** T007: data-model.md SourceInfo.icon and SourceInfo.isKnown (research.md R7). */
class SourceCatalogTest {
    @Test
    fun everyKnownSourceHasItsOwnIcon() {
        val expected =
            mapOf(
                "youtube" to SourceIcon.YOUTUBE,
                "tiktok" to SourceIcon.TIKTOK,
                "instagram" to SourceIcon.INSTAGRAM,
                "facebook" to SourceIcon.FACEBOOK,
                "x" to SourceIcon.X,
                "threads" to SourceIcon.THREADS,
                "spotify" to SourceIcon.SPOTIFY,
                "podcast" to SourceIcon.PODCAST,
                "rss" to SourceIcon.RSS,
                "web" to SourceIcon.WEB,
                "local_folder" to SourceIcon.YOUR_FILES,
                "your_files" to SourceIcon.YOUR_FILES,
            )
        expected.forEach { (key, icon) ->
            val info = SourceCatalog.lookup(key, ItemKind.Video)
            assertEquals(icon, info.icon, key)
            assertTrue(info.isKnown, key)
            assertEquals(key, info.key)
        }
    }

    @Test
    fun brandsAreShownWithTheirOwnLogosAndEverythingElseWithMeTimeGlyphs() {
        val brands =
            setOf(
                SourceIcon.YOUTUBE,
                SourceIcon.TIKTOK,
                SourceIcon.INSTAGRAM,
                SourceIcon.FACEBOOK,
                SourceIcon.X,
                SourceIcon.THREADS,
                SourceIcon.SPOTIFY,
                SourceIcon.RSS,
            )
        SourceIcon.entries.forEach { icon ->
            assertEquals(icon in brands, icon.isBrandLogo, icon.name)
        }
    }

    @Test
    fun matchingIgnoresCaseAndSurroundingSpace() {
        assertEquals(SourceIcon.YOUTUBE, SourceCatalog.lookup("YouTube", ItemKind.Video).icon)
        assertEquals(SourceIcon.X, SourceCatalog.lookup(" X ", ItemKind.Link).icon)
    }

    @Test
    fun unknownSourcesGetTheGenericIconForTheKind() {
        val cases =
            mapOf(
                ItemKind.Video to SourceIcon.GENERIC_VIDEO,
                ItemKind.PodcastEpisode to SourceIcon.GENERIC_PODCAST,
                ItemKind.Article to SourceIcon.GENERIC_LINK,
                ItemKind.Link to SourceIcon.GENERIC_LINK,
                ItemKind.LocalMedia to SourceIcon.GENERIC_FILE,
                ItemKind.Unknown("hologram") to SourceIcon.GENERIC,
            )
        cases.forEach { (kind, icon) ->
            val info = SourceCatalog.lookup("vimeo", kind)
            assertEquals(icon, info.icon, kind.raw)
            assertFalse(info.isKnown)
            assertEquals("vimeo", info.key)
        }
    }
}
