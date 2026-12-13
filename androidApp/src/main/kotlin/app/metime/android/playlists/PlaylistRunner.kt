package app.metime.android.playlists

import android.app.Activity
import android.net.Uri
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import app.metime.android.R
import app.metime.android.open.Browsers
import app.metime.android.shell.AppSession
import app.metime.android.shows.ReaderTarget
import app.metime.core.playlists.PlayStep
import app.metime.core.playlists.PlayThrough
import app.metime.core.playlists.PlaylistTarget
import app.metime.core.shows.EpisodeOpenResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference

/**
 * Runs the play-through for one app session (research R6, R7), whether or not MeTime is on screen:
 * each start the core publishes ([PlayThrough.startId]) is carried out once, through the app's
 * player for episodes, and through the opener, which needs MeTime's activity, for videos and pages.
 * The player's ends and failures move it on, a hand-off waits for Next, and MeTime's coming to the
 * front or leaving it is reported, so a video waits while MeTime is in the background (FR-047).
 * Main thread only.
 */
class PlaylistRunner(
    private val session: AppSession,
    private val scope: CoroutineScope,
) {
    private val playback get() = session.core.playlistPlayback

    /** MeTime's resumed activity, which the opener needs; null while none is. */
    private var host: WeakReference<Activity>? = null

    /** The last start carried out, so each runs once (and a recreated activity starts nothing). */
    private var lastStart = -1L

    /** A video or page start waiting for MeTime's activity to come back. */
    private var waitingForHost: PlayThrough? = null

    private var lastStep: PlayStep? = null

    private var following: Job? = null
    private var stopped = false

    private val reader = MutableStateFlow<ReaderTarget?>(null)

    /** A playlist's post or file-less episode, shown in the reader over MeTime (open and wait). */
    val reading: StateFlow<ReaderTarget?> = reader.asStateFlow()

    /** Short messages for the shell to show ("That item couldn't be played…"). */
    val notices = MutableSharedFlow<Int>(replay = 1, extraBufferCapacity = 4)

    private val front =
        object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                session.launch { playlistPlayback.foreground(true) }
            }

            override fun onStop(owner: LifecycleOwner) {
                session.launch { playlistPlayback.foreground(false) }
            }
        }

    /** Starts following the play-through; called once, on the main thread. */
    fun start() {
        if (stopped) return
        hook()
        ProcessLifecycleOwner.get().lifecycle.addObserver(front)
        following =
            scope.launch(Dispatchers.Main) {
                session.awaitStarted()
                playback.state.collect(::onState)
            }
    }

    /** The session is ending: let go of the player, the opener and the app's lifecycle. */
    fun stop() {
        stopped = true
        notices.resetReplayCache()
        // Never ends on its own: the session waits for its work to finish before closing.
        following?.cancel()
        following = null
        ProcessLifecycleOwner.get().lifecycle.removeObserver(front)
        session.episodes?.let { player ->
            player.onEnded = null
            player.onFailed = null
        }
        session.opening?.let { opener ->
            opener.onHandedOff = null
            opener.onFailed = null
            opener.tabItems = { emptyList() }
        }
        closeReader()
    }

    /** MeTime's activity is resumed (or not, [activity] null): a waiting video or page opens now. */
    fun hostChanged(activity: Activity?) {
        host = activity?.let(::WeakReference)
        if (activity == null) return
        val waiting = waitingForHost ?: return
        waitingForHost = null
        if (playback.state.value?.startId == waiting.startId) run(waiting)
    }

    /** The reader went (Done, back): its reading ends; the playlist waits for Next. */
    fun closeReader() {
        val target = reader.value ?: return
        reader.value = null
        val closedAt = session.core.nowMillis()
        target.session?.let { reading -> session.launch { reading.close(closedAt) } }
    }

    private fun onState(current: PlayThrough?) {
        val step = current?.step
        if (current == null || current.startId != lastStart) {
            // An open still waiting for a viewer to close belongs to the entry left behind.
            session.opening?.dropQueued()
            waitingForHost = null
        }
        // Moving from an episode to anything else stops it; a stopped playlist leaves it playing (FR-048).
        if (lastStep is PlayStep.Listen && step != null && step != lastStep) {
            if (step !is PlayStep.Listen) session.episodes?.stop()
        }
        // A post in the reader belongs to its own start: any new one (or none) closes it.
        if (current == null || current.startId != lastStart) closeReader()
        lastStep = step
        if (current == null || current.startId == lastStart) return
        lastStart = current.startId
        run(current)
    }

    private fun run(current: PlayThrough) {
        val core = session.core
        when (val step = current.step) {
            is PlayStep.Listen -> session.episodes?.play(step.episodeId, core)
            is PlayStep.Watch -> open(current, step.itemId)
            is PlayStep.OpenAndWait ->
                when (val target = step.target) {
                    is PlaylistTarget.Item -> open(current, target.itemId)
                    is PlaylistTarget.Episode -> scope.launch(Dispatchers.Main) { openEpisode(current, target) }
                }
            // T037, simplified on Android: the entry opens when MeTime is in front again (R7);
            // there's no "Up next" notification yet.
            is PlayStep.WaitingInBackground -> Unit
            PlayStep.Ended -> {
                notices.tryEmit(R.string.playlist_ended)
                session.launch { if (playlistPlayback.state.value == current) playlistPlayback.stop() }
            }
        }
    }

    private fun open(
        current: PlayThrough,
        itemId: String,
    ) {
        // The embed viewer already shows it (Previous's restart there): the viewer starts it again itself.
        if (session.opening?.embedSession?.itemId == itemId) return
        val activity = host?.get()?.takeUnless { it.isFinishing || it.isDestroyed }
        if (activity == null) {
            waitingForHost = current
            return
        }
        session.opening?.openWhenFree(activity, itemId)
    }

    private suspend fun openEpisode(
        current: PlayThrough,
        target: PlaylistTarget.Episode,
    ) {
        val core = session.core
        val result = playlistCall { core.shows.openEpisode(target.episodeId) }
        // The playlist moved on during the read: this start is over (a reading session opened is closed).
        if (playback.state.value?.startId != current.startId) {
            (result as? EpisodeOpenResult.Reader)?.session?.let { reading ->
                val at = core.nowMillis()
                session.launch { reading.close(at) }
            }
            return
        }
        when (result) {
            is EpisodeOpenResult.Reader -> {
                closeReader()
                reader.value = ReaderTarget(result.page, result.session)
            }
            is EpisodeOpenResult.Browser -> {
                val activity = host?.get()?.takeUnless { it.isFinishing || it.isDestroyed }
                if (activity != null) {
                    Browsers.open(activity, Uri.parse(result.url))
                    playlistCall { core.playlistPlayback.handedOff() }
                } else {
                    // MeTime isn't in front yet (a viewer or the tab is closing): it opens when it is.
                    waitingForHost = current
                }
            }
            EpisodeOpenResult.NotOpenable, EpisodeOpenResult.NotFound, null -> failed(target)
        }
    }

    /** An entry couldn't be played: passed over with a message (FR-046). */
    fun failed(target: PlaylistTarget) {
        notices.tryEmit(R.string.playlist_item_skipped)
        session.launch { playlistPlayback.itemFailed(target) }
    }

    private fun isCurrentItem(itemId: String): Boolean {
        val step = playback.state.value?.step
        return step == PlayStep.Watch(itemId) || step == PlayStep.OpenAndWait(PlaylistTarget.Item(itemId))
    }

    private fun hook() {
        session.episodes?.let { player ->
            player.onEnded = { id ->
                val live = playback.state.value
                if (live?.step ==
                    PlayStep.Listen(id)
                ) {
                    session.launch { playlistPlayback.itemEnded(PlaylistTarget.Episode(id)) }
                }
                // While a playlist plays, it decides what comes next: an episode from before it
                // ending starts nothing of its own (which would stop the playlist).
                live != null && live.step != PlayStep.Ended
            }
            player.onFailed = { id ->
                val ours = playback.state.value?.step == PlayStep.Listen(id)
                if (ours) failed(PlaylistTarget.Episode(id))
                ours
            }
        }
        session.opening?.let { opener ->
            opener.onHandedOff =
                { itemId -> if (isCurrentItem(itemId)) session.launch { playlistPlayback.handedOff() } }
            opener.onFailed = { itemId ->
                val ours = isCurrentItem(itemId)
                if (ours) failed(PlaylistTarget.Item(itemId))
                ours
            }
            opener.tabItems = {
                val live = playback.state.value
                val activity = host?.get()
                if (live != null && live.step != PlayStep.Ended && activity != null) {
                    listOf(activity.getString(R.string.playlist_next) to PlaylistNextActivity.pendingIntent(activity))
                } else {
                    emptyList()
                }
            }
        }
    }
}
