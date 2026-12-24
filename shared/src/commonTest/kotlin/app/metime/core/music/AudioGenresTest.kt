package app.metime.core.music

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Which albums' cards show the music icon, and which the audio icon (FR-020a). */
class AudioGenresTest {
    @Test
    fun theGenreTellsMusicFromSpokenAudio() {
        listOf("Rock", "World", "Arabic", "R&B", "Pop/Funk", "موسيقى").forEach {
            assertTrue(AudioGenres.isMusic(it, inMusicCatalogue = false), it)
        }
        listOf(
            "Speech",
            "Audio Book",
            "Qur'an",
            "Spoken Word",
            "Religious; Speech",
            "News & Talk",
            "Quran Kareem",
        ).forEach {
            assertFalse(AudioGenres.isMusic(it, inMusicCatalogue = true), it)
        }
    }

    @Test
    fun withoutATellingGenreTheMusicCatalogueDecides() {
        listOf(null, "Other", "Unknown").forEach {
            assertFalse(AudioGenres.isMusic(it, inMusicCatalogue = false), "$it")
            assertTrue(AudioGenres.isMusic(it, inMusicCatalogue = true), "$it")
        }
    }

    @Test
    fun theLibraryCardKnowsWhichItIs() =
        runTest {
            val support = MusicTestSupport().start()
            try {
                support.addAndScan(
                    mapOf(
                        "A/1.mp3" to MusicTestSupport.tags("One", genre = "(17)"),
                        "B/1.mp3" to MusicTestSupport.tags("One", album = "Talks", genre = "(101)"),
                        "C/1.mp3" to MusicTestSupport.tags("One", album = "Untold"),
                    ),
                )
                assertEquals(
                    mapOf("Quiet Hours" to true, "Talks" to false, "Untold" to false),
                    support.libraryAlbums().associate { it.title to it.album?.isMusic },
                )
            } finally {
                support.close()
            }
        }
}
