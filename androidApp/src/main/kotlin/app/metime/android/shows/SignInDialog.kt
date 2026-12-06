package app.metime.android.shows

import android.database.SQLException
import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.metime.android.R
import app.metime.android.theme.Tokens
import app.metime.core.AppCore
import app.metime.core.shows.AddFailure
import app.metime.core.shows.Credentials
import app.metime.core.shows.SignInResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.IOException

/**
 * Signing in to a private feed (feature 005 T083, scenarios 2.3–2.5, FR-020–FR-022): the host it's
 * for is named, the password is never shown, and the feed is checked with it at once. It's kept
 * only on this device. Cancel stops a check in progress, so the user isn't signed in behind their back.
 */
@Composable
fun SignInDialog(
    core: AppCore,
    itemId: String,
    host: String,
    onDone: () -> Unit,
) {
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var signingIn by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }

    fun close() {
        job?.cancel()
        password = ""
        onDone()
    }

    fun signIn() {
        signingIn = true
        message = null
        job =
            scope.launch {
                val result =
                    try {
                        signInOrNull(core, itemId, Credentials(username, password))
                    } finally {
                        signingIn = false
                    }
                when (result) {
                    null -> message = res.getString(R.string.sign_in_failed_try)
                    SignInResult.Ok -> close()
                    SignInResult.Rejected -> message = ShowText.addFailure(res, AddFailure.SIGN_IN_FAILED)
                    is SignInResult.Failed -> message = ShowText.addFailure(res, result.reason)
                }
            }
    }

    AlertDialog(
        onDismissRequest = ::close,
        title = { Text(stringResource(R.string.sign_in_to, host)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Tokens.Spacing.s)) {
                SignInFields(username, { username = it }, password, { password = it }, Modifier.fillMaxWidth())
                Text(stringResource(R.string.sign_in_kept, host), style = MaterialTheme.typography.bodySmall)
                if (signingIn) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(Tokens.Spacing.s),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text(stringResource(R.string.sign_in_checking))
                    }
                }
                message?.let {
                    Text(
                        it,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("sign_in_message"),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = ::signIn,
                enabled = !signingIn && username.isNotEmpty() && password.isNotEmpty(),
                modifier = Modifier.testTag("sign_in_confirm"),
            ) { Text(stringResource(R.string.sign_in)) }
        },
        dismissButton = { TextButton(onClick = ::close) { Text(stringResource(R.string.cancel)) } },
        modifier = Modifier.testTag("sign_in_dialog"),
    )
}

private const val TAG = "MeTime"

/** The sign-in's result, or null when the library couldn't answer (closed, damaged, failing). */
private suspend fun signInOrNull(
    core: AppCore,
    itemId: String,
    credentials: Credentials,
): SignInResult? =
    try {
        core.shows.signIn(itemId, credentials)
    } catch (e: CancellationException) {
        throw e // Not a library error: the caller went.
    } catch (e: IllegalStateException) {
        signInFailed(e)
    } catch (e: SQLException) {
        signInFailed(e)
    } catch (e: IOException) {
        signInFailed(e)
    }

private fun signInFailed(error: Exception): SignInResult? {
    Log.w(TAG, "Sign-in failed: ${error::class.simpleName}")
    return null
}
