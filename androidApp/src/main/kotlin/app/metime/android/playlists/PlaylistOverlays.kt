package app.metime.android.playlists

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.metime.android.shell.AppSession
import app.metime.android.shows.ReaderScreen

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
    val snackbars = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val actions = rememberPlaylistActions(session.core, snackbars, scope) { session.playlistRoute.value = null }
    val host = remember(snackbars, scope, actions) { PlaylistsHost(snackbars, scope, actions) }
    val route by session.playlistRoute.collectAsState()
    Box(Modifier.fillMaxSize()) {
        val open = route
        if (open == null) {
            PlaylistsScreen(session, host)
        } else {
            PlaylistScreen(session, open, onBack = { session.playlistRoute.value = null }, host = host)
        }
        // Here, not on either screen: a delete's or removal's Undo outlives the playlist screen.
        SnackbarHost(
            snackbars,
            Modifier.align(Alignment.BottomCenter).padding(bottom = FAB_CLEARANCE).testTag("playlists_snackbars"),
        )
    }
}

/** The Playlists area's messages, and the scope their Undo runs in (Story 5, FR-031). */
class PlaylistsHost internal constructor(
    val snackbars: SnackbarHostState,
    val scope: kotlinx.coroutines.CoroutineScope,
    internal val actions: PlaylistActions,
)

/**
 * Feature 006 over every area: "Add to playlist", the reader for a playlist's post, its messages,
 * and telling the session's [PlaylistRunner] which activity can open videos and pages.
 */
@Composable
fun PlaylistOverlays(session: AppSession) {
    val runner = session.playlistRunner ?: return
    val res = LocalResources.current
    val activity = LocalActivity.current
    val adding by session.addToPlaylist.collectAsState()
    adding?.let { target ->
        AddToPlaylistSheet(session.core, target) { message ->
            session.addToPlaylist.value = null
            message?.let { session.notices.tryEmit(it) }
        }
    }
    LifecycleResumeEffect(runner, activity) {
        // A custom tab or a source's app covered MeTime: its viewing ends on return, so the next opens.
        session.opening?.returned()
        runner.hostChanged(activity)
        onPauseOrDispose { runner.hostChanged(null) }
    }
    LaunchedEffect(runner) {
        runner.notices.collect {
            // Kept while no screen was showing (screen locked); shown once, then forgotten.
            runner.notices.resetReplayCache()
            session.notices.tryEmit(res.getString(it))
        }
    }
    val reading by runner.reading.collectAsState()
    reading?.let { target -> ReaderScreen(target.page, target.session, onClose = runner::closeReader) }
}
