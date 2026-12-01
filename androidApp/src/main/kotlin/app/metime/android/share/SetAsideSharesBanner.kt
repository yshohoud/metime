package app.metime.android.share

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.metime.android.R
import app.metime.android.shell.AppSession

/**
 * Shows [SetAsideSharesBanner] when shares were set aside since the user was last told; checked
 * each time the Library shows.
 */
@Composable
fun SetAsideSharesNotice(session: AppSession) {
    var count by remember { mutableIntStateOf(0) }
    LaunchedEffect(session) { session.launch { count = capture.unseenSetAside() } }
    if (count > 0) {
        SetAsideSharesBanner(count, onDismiss = {
            val seen = count
            count = 0
            session.launch { capture.acknowledgeSetAside(seen) }
        })
    }
}

/**
 * Shares that couldn't be saved and were set aside (T076a, invariant 6): the user is told, once,
 * with what to do. The shares are kept for export or support.
 */
@Composable
fun SetAsideSharesBanner(
    count: Int,
    onDismiss: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier =
            Modifier
                .fillMaxWidth()
                .testTag("banner_set_aside_shares")
                .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Info, contentDescription = null)
            Text(
                pluralStringResource(R.plurals.set_aside_shares, count, count),
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
            )
            TextButton(
                onClick = onDismiss,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSecondaryContainer),
            ) { Text(stringResource(R.string.dismiss)) }
        }
    }
}
