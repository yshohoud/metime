package app.metime.android.shell

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.metime.android.R
import app.metime.core.RecoveredKind
import app.metime.core.RecoveryReport
import app.metime.core.StartupProgress

/**
 * Honest startup messages (T045, FR-010, Constitution XI). The "Export what can be read" and
 * "Contact support" actions are added by US4 (T100) and US3.
 */
@Composable
fun LowStorageBanner(onDismiss: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        modifier =
            Modifier
                .fillMaxWidth()
                .testTag(
                    "banner_low_storage",
                ).semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp).safeDrawingPadding(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Storage, contentDescription = null)
            Text(
                stringResource(R.string.low_storage_banner),
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
            )
            // On-container colour, so the button text meets WCAG AA on the banner (T139).
            TextButton(
                onClick = onDismiss,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onErrorContainer),
            ) { Text(stringResource(R.string.dismiss)) }
        }
    }
}

@Composable
fun RepairProgressScreen(progress: StartupProgress) {
    FullScreenMessage(
        tag = "screen_repairing",
        title = stringResource(R.string.repairing_title),
        body = stringResource(R.string.repairing_body),
    ) {
        val total = progress.totalRowsEstimate
        if (total != null && total > 0) {
            LinearProgressIndicator(
                progress = { (progress.rowsProcessed.toFloat() / total).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }
}

@Composable
fun UnexpectedErrorScreen(onTryAgain: () -> Unit) =
    FullScreenMessage(
        tag = "screen_unexpected_error",
        title = stringResource(R.string.unexpected_error_title),
        body = stringResource(R.string.unexpected_error_body),
    ) { TryAgainButton(onTryAgain) }

/** The library needs repair but the device is too full (T132). Nothing was changed. */
@Composable
fun RepairNeedsSpaceScreen(
    neededBytes: Long,
    onTryAgain: () -> Unit,
) {
    val context = LocalContext.current
    FullScreenMessage(
        tag = "screen_repair_needs_space",
        title = stringResource(R.string.repair_needs_space_title),
        body = stringResource(R.string.repair_needs_space_body, Formatter.formatShortFileSize(context, neededBytes)),
    ) { TryAgainButton(onTryAgain) }
}

@Composable
private fun TryAgainButton(onClick: () -> Unit) {
    Button(onClick = onClick, modifier = Modifier.testTag("button_try_again")) {
        Text(stringResource(R.string.try_again))
    }
}

@Composable
fun MigrationFailedScreen(onExport: () -> Unit) =
    FullScreenMessage(
        tag = "screen_migration_failed",
        title = stringResource(R.string.migration_failed_title),
        body = stringResource(R.string.migration_failed_body),
    ) { SalvageButton(onExport) }

/** "Export what can be read" (T100, FR-010): a copy of everything still readable, as a file. */
@Composable
private fun SalvageButton(onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.testTag("button_salvage_export")) {
        Text(stringResource(R.string.export_what_can_be_read))
    }
}

@Composable
fun LibraryRecoveredDialog(
    report: RecoveryReport,
    onDismiss: () -> Unit,
    onExport: () -> Unit,
) {
    val title: String
    val body: String
    if (report.nothingRecovered) {
        title = stringResource(R.string.recovered_empty_title)
        body = stringResource(R.string.recovered_empty_body)
    } else {
        val r = report.recovered
        title = stringResource(R.string.recovered_title)
        val counts =
            stringResource(
                R.string.recovered_body,
                pluralStringResource(R.plurals.count_items, r.items, r.items),
                pluralStringResource(R.plurals.count_playlists, r.playlists, r.playlists),
                pluralStringResource(R.plurals.count_notes, r.notes, r.notes),
            )
        val skipped = report.skipped.total
        val skippedText = if (skipped > 0) " " + stringResource(R.string.recovered_skipped, skipped) else ""
        // Content lost in numbers that couldn't be counted is named (T133).
        val incompleteText =
            report.incomplete
                .sorted()
                .map {
                    stringResource(
                        it.lostMessage(),
                    )
                }.joinToString("") { " $it" }
        body = counts + skippedText + incompleteText
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("dialog_recovered"),
        title = { Text(title) },
        // Scrolls, so nothing is cut off at the largest font size (T127).
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { Text(body) } },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("dialog_recovered_ok")) {
                Text(stringResource(R.string.ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onExport, modifier = Modifier.testTag("button_salvage_export")) {
                Text(stringResource(R.string.export_what_can_be_read))
            }
        },
    )
}

private fun RecoveredKind.lostMessage(): Int =
    when (this) {
        RecoveredKind.ITEMS -> R.string.recovered_incomplete_items
        RecoveredKind.NOTES -> R.string.recovered_incomplete_notes
        RecoveredKind.PLAYLISTS -> R.string.recovered_incomplete_playlists
        RecoveredKind.HISTORY -> R.string.recovered_incomplete_history
    }

@Composable
private fun FullScreenMessage(
    tag: String,
    title: String,
    body: String,
    extra: @Composable () -> Unit = {},
) {
    Surface(Modifier.fillMaxSize().testTag(tag)) {
        Column(
            Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        ) {
            Text(title, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })
            Text(body, style = MaterialTheme.typography.bodyLarge)
            extra()
        }
    }
}
