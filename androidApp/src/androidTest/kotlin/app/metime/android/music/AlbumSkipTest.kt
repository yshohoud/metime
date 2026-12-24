package app.metime.android.music

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.metime.android.player.TrackPlace
import app.metime.android.privacy.MusicFixtures
import app.metime.android.shell.TestApp
import app.metime.core.music.AlbumDetail
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Next and Previous through a real album (feature 007, FR-030, FR-032), by the app's own
 * AlbumPlayback. The fixture folder has no files behind its references, so nothing is heard: each
 * test skips in one step on the main thread, before the player can say so.
 */
@RunWith(AndroidJUnit4::class)
class AlbumSkipTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val player get() = TestApp.app.episodePlayer
    private val session get() = TestApp.app.session.value

    @Before
    fun setUp() {
        TestApp.freshInstall()
        runBlocking { MusicFixtures.scan(session.core) }
    }

    @After
    fun tearDown() {
        instrumentation.runOnMainSync { player.stop() }
        TestApp.freshInstall()
    }

    private fun album(): AlbumDetail =
        runBlocking {
            val items =
                session.core.libraryFeed
                    .firstPage(limit = 50)
                    .items
            checkNotNull(session.core.music.album(items.single { it.title == "Quiet Hours" }.id))
        }

    private fun playing() = player.current.value?.let { it.title to it.track }

    private fun onMain(block: () -> Unit) = instrumentation.runOnMainSync(block)

    @Test
    fun nextAndPreviousFollowTheAlbumsOrder() {
        val album = album()
        val titles = album.tracks.map { it.title }
        val seen = mutableListOf<Pair<String, TrackPlace?>?>()
        // Next is the user's own: it moves on with "Play next automatically" off too (FR-031).
        runBlocking { session.core.settings.setAutoPlayNext(false) }
        onMain {
            checkNotNull(session.albumPlayback(TestApp.app.resources)).play(album, album.tracks.first().id)
            seen += playing()
            repeat(3) {
                player.nextTrack()
                seen += playing()
            }
            player.previousTrack()
            seen += playing()
        }
        val more = TrackPlace(hasNext = true)
        val last = TrackPlace(hasNext = false)
        assertEquals(
            listOf(titles[0] to more, titles[1] to more, titles[2] to last, titles[2] to last, titles[1] to more),
            seen,
        )
    }

    @Test
    fun aTrackSkippedBeforeItStartsKeepsItsPlace() {
        val album = album()
        val second = album.tracks[1].id
        runBlocking { session.core.music.played(second, SAVED_PLACE, ended = false) }
        onMain {
            checkNotNull(session.albumPlayback(TestApp.app.resources)).play(album, album.tracks.first().id)
            player.nextTrack()
            player.nextTrack()
        }
        runBlocking { session.launch { }.join() }
        assertEquals(SAVED_PLACE, album().tracks.single { it.id == second }.progressSeconds)
    }

    private companion object {
        const val SAVED_PLACE = 2L
    }
}
