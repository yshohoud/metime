package app.metime.android.playlists

import android.util.Log
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import app.metime.android.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val TAG = "MeTime"

/**
 * Runs a playlist call; null when the library closed meanwhile (a restart or an erase), which the
 * caller shows as a failure. Expected outcomes come back as the core's typed results.
 */
internal suspend fun <T> playlistCall(call: suspend () -> T): T? =
    try {
        call()
    } catch (e: CancellationException) {
        throw e
    } catch (e: IllegalStateException) {
        Log.w(TAG, "Playlist call failed: ${e::class.simpleName}")
        null
    }

/**
 * Asks for a playlist's name (FR-001, FR-003). [submit] returns the message to show under the field
 * when the name is refused, or null when it was taken and the dialog can close.
 */
@Composable
fun PlaylistNameDialog(
    title: String,
    confirm: String,
    initial: String,
    submit: suspend (String) -> String?,
    onDismiss: () -> Unit,
) {
    var value by remember { mutableStateOf(TextFieldValue(initial, TextRange(initial.length))) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }

    fun send() {
        if (busy) return
        busy = true
        scope.launch {
            error = submit(value.text)
            busy = false
            if (error == null) onDismiss()
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(
                    value = value,
                    onValueChange = {
                        value = it
                        error = null
                    },
                    label = { Text(stringResource(R.string.playlist_name)) },
                    singleLine = true,
                    isError = error != null,
                    supportingText = error?.let { message -> { Text(message) } },
                    keyboardOptions =
                        KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { send() }),
                    modifier =
                        Modifier
                            .focusRequester(focus)
                            .semantics { error?.let { error(it) } }
                            .testTag("playlist_name_field"),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = ::send, enabled = !busy, modifier = Modifier.testTag("playlist_name_confirm")) {
                Text(confirm)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
        modifier = Modifier.testTag("playlist_name_dialog"),
    )
    LaunchedEffect(Unit) { focus.requestFocus() }
}

/** How long Undo is offered: 10 s, or longer when accessibility settings ask for it (as the Library's delete). */
@Composable
internal fun rememberUndoMillis(): Long {
    val context = androidx.compose.ui.platform.LocalContext.current
    return remember(context) {
        context
            .getSystemService(android.view.accessibility.AccessibilityManager::class.java)
            ?.getRecommendedTimeoutMillis(
                UNDO_OFFER_MILLIS,
                android.view.accessibility.AccessibilityManager.FLAG_CONTENT_TEXT or
                    android.view.accessibility.AccessibilityManager.FLAG_CONTENT_CONTROLS,
            )?.toLong() ?: UNDO_OFFER_MILLIS.toLong()
    }
}

private const val UNDO_OFFER_MILLIS = 10_000

/**
 * Offers Undo for [offerMillis] in [snackbars]; runs [undo] when it's taken and says so when that
 * fails. Each offer is its own (compared by identity), as the Library's delete.
 */
internal suspend fun offerUndo(
    snackbars: androidx.compose.material3.SnackbarHostState,
    message: String,
    undoLabel: String,
    failedMessage: String,
    offerMillis: Long,
    undo: suspend () -> Boolean,
) {
    val offer = UndoVisuals(message, undoLabel)
    val result =
        kotlinx.coroutines.coroutineScope {
            val timeout =
                launch {
                    androidx.compose.runtime
                        .snapshotFlow { snackbars.currentSnackbarData }
                        .first { it?.visuals === offer }
                    kotlinx.coroutines.delay(offerMillis)
                    snackbars.currentSnackbarData?.takeIf { it.visuals === offer }?.dismiss()
                }
            snackbars.showSnackbar(offer).also { timeout.cancel() }
        }
    if (result == androidx.compose.material3.SnackbarResult.ActionPerformed && !undo()) {
        snackbars.showSnackbar(failedMessage)
    }
}

private class UndoVisuals(
    override val message: String,
    override val actionLabel: String,
) : androidx.compose.material3.SnackbarVisuals {
    override val withDismissAction = false
    override val duration = androidx.compose.material3.SnackbarDuration.Indefinite
}
