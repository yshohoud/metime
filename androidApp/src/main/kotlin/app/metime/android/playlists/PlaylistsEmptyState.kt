package app.metime.android.playlists

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.metime.android.R
import app.metime.android.shell.EmptyState

@Composable
fun PlaylistsEmptyState() =
    EmptyState(
        tag = "empty_playlists",
        illustration = R.drawable.illustration_playlists,
        headline = stringResource(R.string.empty_playlists_headline),
        body = stringResource(R.string.empty_playlists_body),
        nextStep = stringResource(R.string.empty_playlists_next),
    )
