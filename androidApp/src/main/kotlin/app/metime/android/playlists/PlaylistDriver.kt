package app.metime.android.playlists

import android.app.Activity
import android.net.Uri
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.compose.LifecycleEventEffect
import app.metime.android.R
import app.metime.android.open.Browsers
import app.metime.android.shell.AppSession
import app.metime.android.shows.ReaderScreen
import app.metime.android.shows.ReaderTarget
import app.metime.core.playlists.PlayStep
import app.metime.core.playlists.PlayThrough
import app.metime.core.playlists.PlaylistTarget
import app.metime.core.shows.EpisodeOpenResult

/**
 * Feature 006: the Playlists tab: the empty state until playlists are on for this build, then the
 * list, or the open playlist.
 */
@Composable
fun PlaylistsArea(session: AppSession) {
    if (!session.core.supportsPlaylists) {
        PlaylistsEmptyState()
        return
    }
    val route by session.playlistRoute.collectAsState()
    val open = route
    if (open == null) {
        PlaylistsScreen(session)
    } else {
        PlaylistScreen(session, open, onBack = { session.playlistRoute.value = null })
    }
}

/** Feature 006 over every area: "Add to playlist", and the play-through's driver. */
@Composable
fun PlaylistOverlays(session: AppSession) {
    if (!session.core.supportsPlaylists) return
    val res = LocalResources.current
    val adding by session.addToPlaylist.collectAsState()
    adding?.let { target ->
        AddToPlaylistSheet(session.core, target) { message ->
            session.addToPlaylist.value = null
            message?.let { session.notices.tryEmit(it) }
        }
    }
    PlaylistDriver(session, onNotice = { session.notices.tryEmit(res.getString(it)) })
}

/**
 * Runs the play-through (research R6, R7): each step the core publishes starts its item as the
 * Library or a show would, the player's and viewer's ends move it on, and MeTime's coming to the
 * front or leaving it is reported, so a video waits while MeTime is in the background.
 */
@Composable
private fun PlaylistDriver(
    session: AppSession,
    onNotice: (Int) -> Unit,
) {
    val activity = LocalActivity.current ?: return
    val core = session.core
    val playing by core.playlistPlayback.state.collectAsState()
    var reading by remember { mutableStateOf<ReaderTarget?>(null) }
    PlaylistHooks(session, onNotice)
    // A custom tab or a source's app covered MeTime: its viewing ends on return, so the next opens.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { session.opening?.returned() }
    val current = playing
    val stepKey = current?.let { it.entryId to it.step }
    var lastStep by remember { mutableStateOf<PlayStep?>(null) }
    LaunchedEffect(stepKey) {
        val step = current?.step
        // Moving from an episode to anything else stops it; a stopped playlist leaves it playing (FR-048).
        if (lastStep is PlayStep.Listen && step != null && step !is PlayStep.Listen) session.episodes?.stop()
        if (step !is PlayStep.OpenAndWait) reading = null
        if (step == null) session.opening?.dropQueued()
        lastStep = step
        if (current != null && step != null) {
            start(session, activity, current, step, onNotice) { reading = it }
        }
    }
    reading?.let { target ->
        ReaderScreen(target.page, target.session) {
            reading = null
            val closedAt = core.nowMillis()
            target.session?.let { reading -> session.launch { reading.close(closedAt) } }
        }
    }
}

private suspend fun start(
    session: AppSession,
    activity: Activity,
    current: PlayThrough,
    step: PlayStep,
    onNotice: (Int) -> Unit,
    onReader: (ReaderTarget) -> Unit,
) {
    val core = session.core
    when (step) {
        is PlayStep.Listen -> session.episodes?.play(step.episodeId, core)
        is PlayStep.Watch -> session.opening?.openWhenFree(activity, step.itemId)
        is PlayStep.OpenAndWait ->
            when (val target = step.target) {
                is PlaylistTarget.Item -> session.opening?.openWhenFree(activity, target.itemId)
                is PlaylistTarget.Episode -> openEpisode(session, activity, target, onReader)
            }
        // T037, simplified on Android: MeTime shows the next entry when it's in front again (R7);
        // there's no "Up next" notification yet.
        is PlayStep.WaitingInBackground -> Unit
        PlayStep.Ended -> {
            onNotice(R.string.playlist_ended)
            if (core.playlistPlayback.state.value == current) {
                playlistCall { core.playlistPlayback.stop() }
            }
        }
    }
}

private suspend fun openEpisode(
    session: AppSession,
    activity: Activity,
    target: PlaylistTarget.Episode,
    onReader: (ReaderTarget) -> Unit,
) {
    val core = session.core
    when (val result = playlistCall { core.shows.openEpisode(target.episodeId) }) {
        is EpisodeOpenResult.Reader -> onReader(ReaderTarget(result.page, result.session))
        is EpisodeOpenResult.Browser -> {
            Browsers.open(activity, Uri.parse(result.url))
            playlistCall { core.playlistPlayback.handedOff() }
        }
        EpisodeOpenResult.NotOpenable, EpisodeOpenResult.NotFound, null ->
            playlistCall { core.playlistPlayback.itemFailed(target) }
    }
}

/**
 * Ties the app's players and opener to the play-through while this session lasts: ends and
 * failures move it on, a hand-off waits for Next, the custom tab offers "Next in playlist", and
 * MeTime's process coming to the front or going is reported (R7).
 */
@Composable
private fun PlaylistHooks(
    session: AppSession,
    onNotice: (Int) -> Unit,
) {
    val core = session.core
    val episodes = session.episodes
    val opening = session.opening
    val activity = LocalActivity.current
    DisposableEffect(session, episodes, opening) {
        val playback = core.playlistPlayback
        episodes?.onEnded = { id -> session.launch { playlistPlayback.itemEnded(PlaylistTarget.Episode(id)) } }
        episodes?.onFailed = { id ->
            val ours = playback.state.value?.step == PlayStep.Listen(id)
            if (ours) {
                onNotice(R.string.playlist_item_skipped)
                session.launch { playlistPlayback.itemFailed(PlaylistTarget.Episode(id)) }
            }
            ours
        }
        opening?.onHandedOff = { itemId ->
            val step = playback.state.value?.step
            val ours =
                step == PlayStep.Watch(itemId) || step == PlayStep.OpenAndWait(PlaylistTarget.Item(itemId))
            if (ours) session.launch { playlistPlayback.handedOff() }
        }
        val next = activity?.let { it.getString(R.string.playlist_next) to PlaylistNextActivity.pendingIntent(it) }
        opening?.tabItems = {
            val live = playback.state.value
            if (live != null && live.step != PlayStep.Ended && next != null) listOf(next) else emptyList()
        }
        val process = ProcessLifecycleOwner.get().lifecycle
        val front =
            object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) {
                    session.launch { playlistPlayback.foreground(true) }
                }

                override fun onStop(owner: LifecycleOwner) {
                    session.launch { playlistPlayback.foreground(false) }
                }
            }
        process.addObserver(front)
        onDispose {
            process.removeObserver(front)
            episodes?.onEnded = null
            episodes?.onFailed = null
            opening?.onHandedOff = null
            opening?.tabItems = { emptyList() }
        }
    }
}
