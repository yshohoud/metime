package app.metime.android.settings

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.withResumed
import app.metime.android.R
import app.metime.android.theme.Tokens
import app.metime.core.export.ExportFailure
import app.metime.core.export.ExportProgress
import kotlinx.coroutines.flow.Flow
import java.io.File

/**
 * Runs an export and shows its progress (T098, FR-020, FR-021). Closing the dialog cancels the
 * export, which deletes the unfinished file. When the file is complete, the system share sheet
 * opens so the user can save or send it.
 */
@Composable
fun ExportDialog(
    export: () -> Flow<ExportProgress>,
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var progress by remember { mutableStateOf<ExportProgress?>(null) }
    LaunchedEffect(Unit) { export().collect { progress = it } }
    val done = progress as? ExportProgress.Completed
    // The share sheet opens only while MeTime is on screen: an export that finishes in the
    // background waits for the user to come back (T151). Skipped rows are explained first (T147).
    if (done != null && done.skipped == 0) {
        LaunchedEffect(done) {
            lifecycle.withResumed { share(context, File(done.path)) }
            onDone()
        }
    }
    when (val current = progress) {
        is ExportProgress.Completed ->
            if (current.skipped > 0) {
                AlertDialog(
                    onDismissRequest = onDone,
                    title = { Text(stringResource(R.string.export_title)) },
                    text = { Text(pluralStringResource(R.plurals.export_skipped, current.skipped, current.skipped)) },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                share(context, File(current.path))
                                onDone()
                            },
                            modifier = Modifier.testTag("button_export_share"),
                        ) { Text(stringResource(R.string.export_share)) }
                    },
                    modifier = Modifier.testTag("dialog_export_skipped"),
                )
            }
        is ExportProgress.Failed ->
            AlertDialog(
                onDismissRequest = onDone,
                title = { Text(stringResource(R.string.export_failed_title)) },
                text = { Text(stringResource(current.reason.message())) },
                confirmButton = { TextButton(onClick = onDone) { Text(stringResource(R.string.ok)) } },
                modifier = Modifier.testTag("dialog_export_failed"),
            )
        else -> ProgressDialog(current as? ExportProgress.Writing, onCancel = onDone)
    }
}

/** Progress while the export is written; Cancel stops it and deletes the unfinished file. */
@Composable
private fun ProgressDialog(
    writing: ExportProgress.Writing?,
    onCancel: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text(stringResource(R.string.export_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Tokens.Spacing.s)) {
                if (writing != null && writing.totalItems > 0) {
                    LinearProgressIndicator(
                        progress = { writing.itemsWritten.toFloat() / writing.totalItems },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        pluralStringResource(
                            R.plurals.export_progress,
                            writing.totalItems,
                            writing.itemsWritten,
                            writing.totalItems,
                        ),
                    )
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(stringResource(R.string.export_starting))
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onCancel, modifier = Modifier.testTag("button_export_cancel")) {
                Text(stringResource(R.string.export_cancel))
            }
        },
        modifier = Modifier.testTag("dialog_export"),
    )
}

private fun ExportFailure.message(): Int =
    when (this) {
        ExportFailure.NOT_ENOUGH_SPACE -> R.string.export_failed_space
        ExportFailure.LIBRARY_UNREADABLE -> R.string.export_failed_unreadable
        ExportFailure.IO_ERROR -> R.string.export_failed_io
    }

/** Opens the share sheet with a read-only content:// link to the export (never a file path). */
private fun share(
    context: Context,
    file: File,
) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.exports", file)
    val send =
        Intent(Intent.ACTION_SEND).apply {
            type = "application/json"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri(file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    context.startActivity(
        Intent
            .createChooser(
                send,
                context.getString(R.string.export_share_title),
            ).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
    )
}
