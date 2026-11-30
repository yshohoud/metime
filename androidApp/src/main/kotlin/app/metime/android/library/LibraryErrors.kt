package app.metime.android.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import app.metime.android.R
import app.metime.android.theme.Tokens

/**
 * Nothing could be read: say so plainly, with Try again (research.md R11, Constitution XI). The
 * library itself isn't touched.
 */
@Composable
fun FeedErrorScreen(onRetry: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(Tokens.Spacing.l).testTag("screen_feed_error"),
        verticalArrangement = Arrangement.spacedBy(Tokens.Spacing.m, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            stringResource(R.string.feed_error_title),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = Tokens.Layout.readableWidth),
        )
        Text(
            stringResource(R.string.feed_error_body),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = Tokens.Layout.readableWidth),
        )
        Button(onClick = onRetry, modifier = Modifier.testTag("button_feed_retry")) {
            Text(stringResource(R.string.try_again))
        }
    }
}

/** Part of the library couldn't be read: keep what's shown, say so at the top, offer Try again. */
@Composable
fun FeedErrorBanner(onRetry: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier =
            Modifier
                .fillMaxWidth()
                .testTag("banner_feed_error")
                .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Row(
            Modifier.padding(horizontal = Tokens.Spacing.m, vertical = Tokens.Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.feed_error_banner),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onRetry, modifier = Modifier.testTag("button_feed_retry")) {
                Text(stringResource(R.string.try_again))
            }
        }
    }
}
