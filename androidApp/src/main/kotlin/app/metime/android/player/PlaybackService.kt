package app.metime.android.player

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import app.metime.android.MainActivity
import app.metime.android.MeTimeApplication
import app.metime.android.playlists.previous
import app.metime.core.playlists.PlayStep

/**
 * The episode playing in a media session (feature 005 T085, FR-042): the notification and lock-screen
 * controls, headphone and car buttons, and playing on in the background. The player is the app's
 * one [EpisodePlayer]; this service only shares it with the system.
 */
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val player = (application as MeTimeApplication).episodePlayer.player
        val open =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        session =
            MediaSession
                .Builder(
                    this,
                    PlaylistForwardingPlayer(player, application as MeTimeApplication),
                ).setSessionActivity(open)
                .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    /** MeTime swiped away while paused: nothing keeps playing, so the service goes. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        // The player belongs to the app; only the session is let go.
        session?.release()
        session = null
        super.onDestroy()
    }
}

/**
 * Feature 006 (T033): the notification's, lock screen's and headphones' Next and Previous move the
 * playlist playing (FR-043). Without one, they do what the player alone does.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
private class PlaylistForwardingPlayer(
    player: androidx.media3.common.Player,
    private val metime: MeTimeApplication,
) : androidx.media3.common.ForwardingPlayer(player) {
    private fun playlistLive(): Boolean {
        val session = metime.session.value
        if (!session.core.supportsPlaylists) return false
        val step =
            session.core.playlistPlayback.state.value
                ?.step ?: return false
        return step != PlayStep.Ended
    }

    override fun getAvailableCommands(): androidx.media3.common.Player.Commands =
        super
            .getAvailableCommands()
            .buildUpon()
            .add(COMMAND_SEEK_TO_NEXT)
            .add(COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
            .add(COMMAND_SEEK_TO_PREVIOUS)
            .add(COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
            .build()

    override fun isCommandAvailable(command: Int): Boolean =
        command in NEXT_PREVIOUS || super.isCommandAvailable(command)

    override fun seekToNext() = next { super.seekToNext() }

    override fun seekToNextMediaItem() = next { super.seekToNextMediaItem() }

    override fun seekToPrevious() = previous { super.seekToPrevious() }

    override fun seekToPreviousMediaItem() = previous { super.seekToPreviousMediaItem() }

    private inline fun next(alone: () -> Unit) {
        if (playlistLive()) metime.session.value.launch { playlistPlayback.next() } else alone()
    }

    private inline fun previous(alone: () -> Unit) {
        if (playlistLive()) previous(metime.session.value) else alone()
    }

    private companion object {
        val NEXT_PREVIOUS =
            setOf(
                COMMAND_SEEK_TO_NEXT,
                COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                COMMAND_SEEK_TO_PREVIOUS,
                COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
            )
    }
}
