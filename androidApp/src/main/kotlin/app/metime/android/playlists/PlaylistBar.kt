package app.metime.android.playlists

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.metime.android.R
import app.metime.android.player.PlaybackDirection
import app.metime.android.shell.AppSession
import app.metime.android.theme.Tokens
import app.metime.core.playlists.PlayStep
import app.metime.core.playlists.PlaylistBack

/**
 * The playlist playing (FR-043): its name and place ("Drive · 3 of 12"), Previous, Next and Stop,
 * above the mini player in every area and in the embed viewer. A tap on the name opens the playlist.
 * [onOpen] is null where the playlist can't be shown (the viewer).
 */
@Composable
fun PlaylistBar(
    session: AppSession,
    onOpen: ((String) -> Unit)? = { id ->
        session.playlistRoute.value = id
        session.areaCorrections.tryEmit(app.metime.core.navigation.Area.PLAYLISTS)
    },
) {
    val core = session.core
    if (!core.supportsPlaylists) return
    val playing by core.playlistPlayback.state.collectAsState()
    val live = playing?.takeIf { it.step != PlayStep.Ended } ?: return
    PlaylistBarContent(
        live,
        onOpen = onOpen?.let { open -> { open(live.playlistId) } },
        onPrevious = { previous(session) },
        onNext = { session.launch { playlistPlayback.next() } },
        onStop = { stop(session) },
    )
}

/** The bar itself, for [live]; stateless, so screenshots show it. */
@Composable
internal fun PlaylistBarContent(
    live: app.metime.core.playlists.PlayThrough,
    onOpen: (() -> Unit)?,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onStop: () -> Unit,
) {
    val position = stringResource(R.string.playlist_bar_position, live.playlistName, live.index + 1, live.count)
    Surface(
        tonalElevation = 2.dp,
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.fillMaxWidth().testTag("playlist_bar"),
    ) {
        Row(
            Modifier.padding(start = Tokens.Spacing.m, end = Tokens.Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.AutoMirrored.Filled.PlaylistPlay, contentDescription = null)
            Column(
                Modifier
                    .weight(1f)
                    .padding(horizontal = Tokens.Spacing.s)
                    .then(
                        if (onOpen != null) {
                            Modifier.clickable(onClickLabel = stringResource(R.string.playlist_open), onClick = onOpen)
                        } else {
                            Modifier
                        },
                    ).semantics(mergeDescendants = true) {},
            ) {
                Text(
                    position,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (live.waitsForNext()) {
                    Text(
                        stringResource(
                            if (live.handedOff) R.string.playlist_waiting else R.string.playlist_next_when_ready,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            PlaylistBarSteps(onPrevious, onNext)
            IconButton(onClick = onStop, modifier = Modifier.testTag("playlist_bar_stop")) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.playlist_stop))
            }
        }
    }
}

@Composable
private fun PlaylistBarSteps(
    onPrevious: () -> Unit,
    onNext: () -> Unit,
) = PlaybackDirection {
    Row {
        IconButton(onClick = onPrevious, modifier = Modifier.testTag("playlist_bar_previous")) {
            Icon(Icons.Filled.SkipPrevious, contentDescription = stringResource(R.string.playlist_previous))
        }
        IconButton(onClick = onNext, modifier = Modifier.testTag("playlist_bar_next")) {
            Icon(Icons.Filled.SkipNext, contentDescription = stringResource(R.string.playlist_next))
        }
    }
}

/** Previous (FR-043): the entry before within an episode's first 5 seconds, else its start again. */
internal fun previous(session: AppSession) {
    val episodes = session.episodes
    val live = session.core.playlistPlayback.state.value ?: return
    val listening = (live.step as? PlayStep.Listen)?.episodeId
    // Only the playlist's own episode counts: another one playing keeps its place.
    val ours = listening != null && episodes?.current?.value?.episodeId == listening
    // A video in the embed viewer reports its place too: after 5 s, Previous restarts it (FR-043).
    val watching = (live.step as? PlayStep.Watch)?.itemId
    val viewer = session.opening?.embedSession?.takeIf { watching != null && it.itemId == watching }
    val at =
        when {
            ours -> episodes?.positionSeconds() ?: 0
            viewer != null -> viewer.positionSeconds ?: 0
            else -> 0
        }
    session.launch {
        if (playlistPlayback.previous(at) != PlaylistBack.RESTART) return@launch
        if (ours) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                if (episodes?.current?.value?.episodeId == listening) episodes?.restart()
            }
        } else {
            // A video or page (or an episode not loaded): the entry starts again from its start.
            playlistPlayback.play(live.playlistId, fromEntryId = live.entryId, fromBeginning = live.fromBeginning)
        }
    }
}

/** Stop keeps the place (FR-048); an episode the playlist was playing stops with it. */
internal fun stop(session: AppSession) {
    val listening =
        session.core.playlistPlayback.state.value
            ?.step is PlayStep.Listen
    if (listening) session.episodes?.stop()
    session.launch { playlistPlayback.stop() }
}
