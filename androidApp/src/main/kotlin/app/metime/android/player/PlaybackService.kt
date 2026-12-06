package app.metime.android.player

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import app.metime.android.MainActivity
import app.metime.android.MeTimeApplication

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
        session = MediaSession.Builder(this, player).setSessionActivity(open).build()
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
