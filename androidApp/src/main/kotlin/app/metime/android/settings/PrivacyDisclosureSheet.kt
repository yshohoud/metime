package app.metime.android.settings

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.metime.android.R

/**
 * Explains what is sent, to whom (Sentry) and why, before a privacy setting turns on (T080,
 * User Story 3 scenario 2). [onConfirm] gets the confirmation time, stored as the consent time.
 */
@Composable
fun PrivacyDisclosureSheet(
    disclosure: Disclosure,
    onConfirm: (consentedAtMillis: Long) -> Unit,
    onCancel: () -> Unit,
) {
    val (title, body) =
        when (disclosure) {
            Disclosure.CRASH_REPORTS -> R.string.disclosure_crash_title to R.string.disclosure_crash_body
            Disclosure.USAGE_DIAGNOSTICS -> R.string.disclosure_usage_title to R.string.disclosure_usage_body
        }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(title)) },
        text = { Text(stringResource(body)) },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(System.currentTimeMillis()) },
                modifier = Modifier.testTag("button_disclosure_confirm"),
            ) { Text(stringResource(R.string.disclosure_turn_on)) }
        },
        dismissButton = {
            TextButton(onClick = onCancel, modifier = Modifier.testTag("button_disclosure_cancel")) {
                Text(stringResource(R.string.disclosure_cancel))
            }
        },
        modifier = Modifier.testTag("dialog_disclosure"),
    )
}
