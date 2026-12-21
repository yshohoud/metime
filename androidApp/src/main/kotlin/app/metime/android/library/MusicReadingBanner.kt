package app.metime.android.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.metime.android.R
import app.metime.android.shell.AppSession
import app.metime.android.theme.Tokens

/** While music folders are read (feature 007, US1): how many files are done, announced politely. */
@Composable
internal fun MusicReadingBanner(session: AppSession) {
    val scans = session.musicScans ?: return
    val progress by scans.progress.collectAsState()
    val shown = progress ?: return
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Tokens.Spacing.m, vertical = Tokens.Spacing.xs)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag("music_reading"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Tokens.Spacing.s),
    ) {
        CircularProgressIndicator(Modifier.size(MUSIC_PROGRESS_SIZE), strokeWidth = 2.dp)
        Text(
            stringResource(R.string.music_reading, shown.read, shown.total),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

private val MUSIC_PROGRESS_SIZE = 16.dp
