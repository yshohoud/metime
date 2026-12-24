package app.metime.android.player

import android.app.PendingIntent
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import app.metime.android.MainActivity
import app.metime.android.MeTimeApplication
import app.metime.android.R
import app.metime.android.playlists.previous
import app.metime.core.playlists.PlayStep
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * The episode playing in a media session (feature 005 T085, FR-042): the notification and lock-screen
 * controls, headphone and car buttons, and playing on in the background. The player is the app's
 * one [EpisodePlayer]; this service only shares it with the system.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private val scope = MainScope()

    override fun onCreate() {
        super.onCreate()
        // MeTime's own small icon in the notification and on the lock screen, not Media3's play button.
        val notifications = DefaultMediaNotificationProvider.Builder(this).build()
        notifications.setSmallIcon(R.drawable.notification_player)
        setMediaNotificationProvider(notifications)
        val player = (application as MeTimeApplication).episodePlayer.player
        val open =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val forwarding = PlaylistForwardingPlayer(player, application as MeTimeApplication)
        val session =
            MediaSession
                .Builder(this, forwarding)
                .setSessionActivity(open)
                .setMediaButtonPreferences(skips(withSteps = false))
                .build()
        this.session = session
        // Next and Previous come and go with the playlist (R7) or the album's track (feature 007
        // FR-030): the controllers are told each time.
        val episodes = (application as MeTimeApplication).episodePlayer
        scope.launch {
            (application as MeTimeApplication).session.collectLatest { appSession ->
                combine(appSession.core.playlistPlayback.state, episodes.current) { _, _ -> forwarding.steps() }
                    .distinctUntilChanged()
                    .collect { steps ->
                        forwarding.commandsChanged()
                        session.setMediaButtonPreferences(skips(withSteps = steps.isNotEmpty()))
                    }
            }
        }
    }

    /**
     * Back 15 and Forward 30 beside Play, as in the player. In a playlist or an album, Previous and Next take
     * those places (FR-043, feature 007 FR-030) and the skips sit after them.
     */
    private fun skips(withSteps: Boolean): List<CommandButton> {
        fun skip(
            icon: Int,
            command: Int,
            label: Int,
            slot: Int,
        ) = CommandButton
            .Builder(icon)
            .setPlayerCommand(command)
            .setDisplayName(getString(label))
            .apply {
                if (withSteps) {
                    setSlots(
                        CommandButton.SLOT_OVERFLOW,
                    )
                } else {
                    setSlots(slot, CommandButton.SLOT_OVERFLOW)
                }
            }.build()
        return listOf(
            skip(
                CommandButton.ICON_SKIP_BACK_15,
                Player.COMMAND_SEEK_BACK,
                R.string.player_back_15,
                CommandButton.SLOT_BACK,
            ),
            skip(
                CommandButton.ICON_SKIP_FORWARD_30,
                Player.COMMAND_SEEK_FORWARD,
                R.string.player_forward_30,
                CommandButton.SLOT_FORWARD,
            ),
        )
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    /** MeTime swiped away while paused: nothing keeps playing, so the service goes. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        // The player belongs to the app; only the session is let go.
        session?.release()
        session = null
        super.onDestroy()
    }
}

/**
 * Feature 006 (T033): the notification's, lock screen's and headphones' Next and Previous move the
 * playlist playing (FR-043), offered only while one plays. An album's track playing takes them instead
 * (feature 007 FR-030). Without either, the player is as it was.
 */
@OptIn(UnstableApi::class)
private class PlaylistForwardingPlayer(
    player: Player,
    private val metime: MeTimeApplication,
) : ForwardingPlayer(player) {
    /** The session's listeners, each wrapped so the player's own command changes keep the playlist's. */
    private val listeners = mutableMapOf<Player.Listener, Player.Listener>()

    override fun addListener(listener: Player.Listener) {
        if (listener in listeners) return
        // A new episode loading reports the player's commands, which lack Next: add the playlist's back.
        val wrapped = reportingCommands(listener) { availableCommands }
        listeners[listener] = wrapped
        super.addListener(wrapped)
    }

    override fun removeListener(listener: Player.Listener) {
        listeners.remove(listener)?.let { super.removeListener(it) }
    }

    /** Tells the session's controllers (the notification, the lock screen) what's offered now. */
    fun commandsChanged() {
        val commands = availableCommands
        listeners.values.toList().forEach { it.onAvailableCommandsChanged(commands) }
    }

    fun playlistLive(): Boolean {
        val core = metime.session.value.core
        if (!core.supportsPlaylists) return false
        val step =
            core.playlistPlayback.state.value
                ?.step ?: return false
        return step != PlayStep.Ended
    }

    private fun track() =
        metime.episodePlayer.current.value
            ?.track

    /** The Next and Previous commands offered now; none without a playlist or an album's track. */
    fun steps(): Set<Int> {
        val track = track()
        return when {
            track != null -> if (track.hasNext) NEXT + PREVIOUS else PREVIOUS
            playlistLive() -> NEXT + PREVIOUS
            else -> emptySet()
        }
    }

    override fun getAvailableCommands(): Player.Commands {
        val builder = super.getAvailableCommands().buildUpon()
        steps().forEach { builder.add(it) }
        return builder.build()
    }

    override fun isCommandAvailable(command: Int): Boolean = command in steps() || super.isCommandAvailable(command)

    override fun seekToNext() = next { super.seekToNext() }

    override fun seekToNextMediaItem() = next { super.seekToNextMediaItem() }

    override fun seekToPrevious() = previous { super.seekToPrevious() }

    override fun seekToPreviousMediaItem() = previous { super.seekToPreviousMediaItem() }

    private inline fun next(alone: () -> Unit) {
        when {
            track() != null -> metime.episodePlayer.nextTrack()
            playlistLive() -> metime.session.value.launch { playlistPlayback.next() }
            else -> alone()
        }
    }

    private inline fun previous(alone: () -> Unit) {
        when {
            track() != null -> metime.episodePlayer.previousTrack()
            playlistLive() -> previous(metime.session.value)
            else -> alone()
        }
    }

    private companion object {
        val NEXT = setOf(COMMAND_SEEK_TO_NEXT, COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
        val PREVIOUS = setOf(COMMAND_SEEK_TO_PREVIOUS, COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
    }
}
