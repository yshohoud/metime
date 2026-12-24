package app.metime.android.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Forward30
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.metime.android.R
import app.metime.android.theme.Tokens

/** The album's next track (feature 007, FR-030); off on the last one. */
@Composable
internal fun NextTrack(
    player: EpisodePlayer,
    track: TrackPlace,
    size: Dp,
) {
    IconButton(onClick = player::nextTrack, Modifier.testTag("player_next_track"), enabled = track.hasNext) {
        Icon(Icons.Filled.SkipNext, stringResource(R.string.player_next_track), Modifier.size(size))
    }
}

/** The album's track before, or this one from its start (feature 007, FR-030). */
@Composable
internal fun PreviousTrack(
    player: EpisodePlayer,
    size: Dp,
) {
    IconButton(onClick = player::previousTrack, Modifier.testTag("player_previous_track")) {
        Icon(Icons.Filled.SkipPrevious, stringResource(R.string.player_previous_track), Modifier.size(size))
    }
}

/** The mini player's last button: the next track for music, forward 30 seconds for an episode. */
@Composable
internal fun NextTrackOrForward(
    player: EpisodePlayer,
    track: TrackPlace?,
) {
    if (track != null) {
        NextTrack(player, track, 24.dp)
        return
    }
    IconButton(onClick = { player.skip(FORWARD_SECONDS) }) {
        Icon(Icons.Filled.Forward30, stringResource(R.string.player_forward_30))
    }
}

/**
 * Playback's buttons and progress run left to right in every language, as their arrows do
 * (Material's bidirectionality guidance): mirrored, Next would point back at Play.
 */
@Composable
internal fun PlaybackDirection(content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr, content = content)

/** The full player's progress and buttons. */
@Composable
internal fun Transport(
    player: EpisodePlayer,
    track: TrackPlace?,
) = PlaybackDirection {
    // One column, spaced as the sheet spaces its parts.
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Tokens.Spacing.l),
    ) {
        Scrubber(player)
        Controls(player, track)
    }
}

@Composable
private fun Controls(
    player: EpisodePlayer,
    track: TrackPlace?,
) {
    val playing by player.isPlaying.collectAsState()
    Row(
        // Five buttons for a track: they share the width, so they fit the narrowest phone.
        if (track != null) Modifier.widthIn(max = TRACK_CONTROLS_WIDTH).fillMaxWidth() else Modifier,
        horizontalArrangement =
            if (track != null) Arrangement.SpaceBetween else Arrangement.spacedBy(Tokens.Spacing.xl),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (track != null) PreviousTrack(player, 36.dp)
        IconButton(onClick = { player.skip(-BACK_SECONDS) }) {
            SkipBackIcon(36.dp)
        }
        IconButton(onClick = player::togglePlay, Modifier.size(72.dp).testTag("player_play")) {
            Icon(
                if (playing) Icons.Filled.PauseCircle else Icons.Filled.PlayCircle,
                stringResource(if (playing) R.string.player_pause else R.string.player_play),
                Modifier.size(72.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
        IconButton(onClick = { player.skip(FORWARD_SECONDS) }) {
            Icon(Icons.Filled.Forward30, stringResource(R.string.player_forward_30), Modifier.size(36.dp))
        }
        if (track != null) NextTrack(player, track, 36.dp)
    }
}

private val TRACK_CONTROLS_WIDTH = 400.dp
