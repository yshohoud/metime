package app.metime.android.player

import android.content.ComponentName
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.metime.android.shell.TestApp
import app.metime.android.support.FakeFeedServer
import app.metime.core.music.AlbumQueue
import app.metime.core.shows.MediaKind
import app.metime.core.shows.PlaybackFailure
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.TimeUnit

/**
 * The lock screen, the notification and headphones follow the episode playing (feature 005 T085): a
 * controller of the media session, as they are, hears playing, pausing and how long the episode is.
 */
@RunWith(AndroidJUnit4::class)
class PlaybackSessionTest {
    private val feeds = FakeFeedServer()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val player get() = TestApp.app.episodePlayer
    private var controller: MediaController? = null

    @Before
    fun setUp() {
        TestApp.freshInstall()
        feeds.start()
    }

    @After
    fun tearDown() {
        instrumentation.runOnMainSync {
            controller?.release()
            player.stop()
        }
        feeds.close()
        TestApp.freshInstall()
    }

    @Test
    fun theSessionFollowsPlayingAndPausing() {
        play()
        val session = connect()

        await("playing") { session.isPlaying }
        await("its place moving") { session.currentPosition > 0 }
        onMain { player.pause() }
        await("paused") { !session.isPlaying }
        onMain { player.resume() }
        await("playing again") { session.isPlaying }

        val duration = onMain { session.duration }
        assertTrue("the episode's length", duration != C.TIME_UNSET && duration > 0)
        val metadata = onMain { session.mediaMetadata }
        assertEquals("Episode 1", metadata.title.toString())
        assertEquals("Fake Mornings", metadata.artist.toString())
    }

    @Test
    fun aMusicTracksArtistAndAlbumReachTheSession() {
        onMain {
            player.load(
                feeds.url("/audio/1.wav"),
                NoFacts,
                startAtSeconds = 0,
                display =
                    PlayerDisplay("track:1", "First Light", "Quiet Hours", null, MediaKind.AUDIO, "The Fixtures"),
            )
        }
        val session = connect()
        await("playing") { session.isPlaying }
        val metadata = onMain { session.mediaMetadata }
        assertEquals("First Light", metadata.title.toString())
        assertEquals("The Fixtures", metadata.artist.toString())
        assertEquals("Quiet Hours", metadata.albumTitle.toString())
    }

    /** Feature 007, FR-030: Next and Previous on the lock screen and headphones move through the album. */
    @Test
    fun nextAndPreviousMoveThroughTheAlbumsTracks() {
        onMain { AlbumOfTwo().load(0) }
        val session = connect()
        await("playing") { session.isPlaying }
        await("Next offered") { session.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT) }

        onMain { session.seekToNext() }
        await("the second track") { session.mediaMetadata.title?.toString() == "Track 2" && session.isPlaying }
        await("no Next on the last track") { !session.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT) }

        // Past its first seconds the track starts again; pressed at once, the one before plays.
        onMain { player.seek(FORWARD_MS / 1_000.0) }
        await("moved on") { session.currentPosition >= FORWARD_MS }
        onMain { session.seekToPrevious() }
        await("the start again") { session.currentPosition < BACK_MS }
        assertEquals("Track 2", onMain { session.mediaMetadata.title.toString() })
        onMain { player.seek(0.0) }
        onMain { session.seekToPrevious() }
        await("the first track") { session.mediaMetadata.title?.toString() == "Track 1" }
    }

    /** Two tracks that follow each other as an album's do, by the core's rule. */
    private inner class AlbumOfTwo {
        fun load(index: Int): Boolean {
            val facts =
                object : EpisodeFacts by NoFacts {
                    override fun skipToNext() = AlbumQueue.next(index, 2)?.let(::load) ?: false

                    override fun skipToPrevious(atSeconds: Long) =
                        AlbumQueue.previous(index, atSeconds)?.let(::load) ?: false
                }
            val place = TrackPlace(hasNext = AlbumQueue.next(index, 2) != null)
            val display =
                PlayerDisplay(
                    "track:$index",
                    "Track ${index + 1}",
                    "Quiet Hours",
                    null,
                    MediaKind.AUDIO,
                    "The Fixtures",
                    track = place,
                )
            player.load(feeds.url("/audio/1.wav"), facts, startAtSeconds = 0, display = display)
            return true
        }
    }

    @Test
    fun theEpisodesArtworkReachesTheSessionAsAPicture() {
        play(artwork = feeds.url("/art.png"))
        val session = connect()
        await("playing") { session.isPlaying }
        await("the artwork") { session.mediaMetadata.artworkData != null }
        val picture = onMain { session.mediaMetadata }
        // A picture, never an address Media3 would fetch itself (invariant 20).
        assertNull(picture.artworkUri)
        assertTrue("still playing", onMain { session.isPlaying })
    }

    @Test
    fun theSessionOffersBack15AndForward30() {
        play()
        val session = connect()
        await("playing") { session.isPlaying }
        val buttons = onMain { session.mediaButtonPreferences }
        assertEquals(
            listOf(Player.COMMAND_SEEK_BACK, Player.COMMAND_SEEK_FORWARD),
            buttons.map { it.playerCommand },
        )
        assertEquals(
            listOf(BACK_MS, FORWARD_MS),
            onMain { listOf(session.seekBackIncrement, session.seekForwardIncrement) },
        )

        onMain { session.seekForward() }
        await("forward 30") { session.currentPosition >= FORWARD_MS }
        onMain { session.seekBack() }
        await("back 15") { session.currentPosition in BACK_MS until FORWARD_MS }
    }

    private fun play(artwork: String? = null) =
        onMain {
            player.load(
                feeds.url("/audio/1.wav"),
                NoFacts,
                startAtSeconds = 0,
                display = PlayerDisplay("episode-1", "Episode 1", "Fake Mornings", artwork, MediaKind.AUDIO),
            )
        }

    private fun connect(): MediaController {
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = onMain { MediaController.Builder(context, token).buildAsync() }
        return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS).also { controller = it }
    }

    private fun await(
        what: String,
        condition: () -> Boolean,
    ) {
        val deadline = System.currentTimeMillis() + TimeUnit.SECONDS.toMillis(TIMEOUT_SECONDS)
        while (!onMain(condition)) {
            assertTrue("the session wasn't told: $what", System.currentTimeMillis() < deadline)
            Thread.sleep(POLL_MILLIS)
        }
    }

    /** [block]'s value, read on the main thread; assertions stay on the test's own thread. */
    private fun <T : Any> onMain(block: () -> T): T {
        lateinit var value: T
        instrumentation.runOnMainSync { value = block() }
        return value
    }

    private object NoFacts : EpisodeFacts {
        override fun started(atSeconds: Long) = Unit

        override fun position(
            seconds: Long,
            durationSeconds: Long?,
        ) = Unit

        override fun paused(atSeconds: Long) = Unit

        override fun ended() = Unit

        override fun failed(kind: PlaybackFailure) = Unit

        override fun stopped(atSeconds: Long) = Unit

        override fun markFinished() = Unit
    }

    private companion object {
        const val TIMEOUT_SECONDS = 15L
        const val POLL_MILLIS = 100L
        const val BACK_MS = 15_000L
        const val FORWARD_MS = 30_000L
    }
}
