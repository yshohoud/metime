package app.metime.android.settings

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.metime.android.R

/**
 * Two deliberate steps before erasing (T098, FR-022): first what will be deleted (and that the
 * user's own folders aren't touched), then a final confirmation.
 */
@Composable
fun EraseConfirmation(
    onErase: () -> Unit,
    onCancel: () -> Unit,
) {
    var confirming by rememberSaveable { mutableStateOf(false) }
    if (!confirming) {
        AlertDialog(
            onDismissRequest = onCancel,
            title = { Text(stringResource(R.string.erase_title)) },
            text = { Text(stringResource(R.string.erase_body)) },
            confirmButton = {
                TextButton(onClick = { confirming = true }, modifier = Modifier.testTag("button_erase_continue")) {
                    Text(stringResource(R.string.erase_continue))
                }
            },
            dismissButton = {
                TextButton(onClick = onCancel, modifier = Modifier.testTag("button_erase_cancel")) {
                    Text(stringResource(R.string.disclosure_cancel))
                }
            },
            modifier = Modifier.testTag("dialog_erase"),
        )
    } else {
        AlertDialog(
            onDismissRequest = onCancel,
            title = { Text(stringResource(R.string.erase_confirm_title)) },
            text = { Text(stringResource(R.string.erase_confirm_body)) },
            confirmButton = {
                TextButton(
                    onClick = onErase,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.testTag("button_erase_confirm"),
                ) { Text(stringResource(R.string.erase_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = onCancel, modifier = Modifier.testTag("button_erase_cancel")) {
                    Text(stringResource(R.string.disclosure_cancel))
                }
            },
            modifier = Modifier.testTag("dialog_erase_confirm"),
        )
    }
}
