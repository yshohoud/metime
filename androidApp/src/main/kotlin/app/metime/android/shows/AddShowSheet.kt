package app.metime.android.shows

import android.content.res.Resources
import android.database.SQLException
import android.util.Log
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.metime.android.R
import app.metime.android.theme.Tokens
import app.metime.core.AppCore
import app.metime.core.shows.AddResult
import app.metime.core.shows.Credentials
import app.metime.core.shows.FoundFeed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.IOException

/** "Add podcast or blog"'s fields and its one add at a time; closing cancels a read in progress. */
@Stable
private class AddShowState(
    private val core: AppCore,
    private val scope: CoroutineScope,
    private val res: Resources,
    private val onShow: (String) -> Unit,
    initialAddress: String?,
) {
    var address by mutableStateOf(initialAddress.orEmpty())
    var adding by mutableStateOf(false)
        private set
    var found by mutableStateOf<List<FoundFeed>>(emptyList())
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var needsSignIn by mutableStateOf(false)
    var signInHost by mutableStateOf<String?>(null)
        private set
    var username by mutableStateOf("")
    var password by mutableStateOf("")
    private var job: Job? = null

    /** No sign-in asked for, or both its fields filled. */
    val signInReady: Boolean
        get() = !needsSignIn || (username.isNotEmpty() && password.isNotEmpty())

    val canAdd: Boolean
        get() = !adding && address.isNotBlank() && signInReady

    fun setSignIn(on: Boolean) {
        needsSignIn = on
        // Hidden fields mustn't keep a password (R5).
        if (!on) password = ""
    }

    fun cancel() {
        job?.cancel()
        password = ""
    }

    fun add(text: String) {
        if (adding) return
        adding = true
        message = null
        job =
            scope.launch {
                val credentials = if (needsSignIn && username.isNotEmpty()) Credentials(username, password) else null
                val result =
                    try {
                        core.shows.add(text, credentials)
                    } catch (e: CancellationException) {
                        throw e // Not a library error: the caller went.
                    } catch (e: IllegalStateException) {
                        // The library closed meanwhile (a restart or an erase).
                        failed(e)
                    } catch (e: SQLException) {
                        failed(e) // A damaged or failing library.
                    } catch (e: IOException) {
                        failed(e)
                    } finally {
                        adding = false
                    }
                result?.let(::show)
            }
    }

    private fun failed(error: Exception): AddResult? {
        Log.w(TAG, "Adding a show failed: ${error::class.simpleName}")
        message = res.getString(R.string.add_show_failed)
        return null
    }

    private fun show(result: AddResult) {
        when (result) {
            is AddResult.Added -> finish(result.itemId)
            is AddResult.AlreadyThere -> finish(result.itemId)
            is AddResult.ChooseFeed -> found = result.feeds
            is AddResult.NeedsSignIn -> {
                signInHost = result.host
                needsSignIn = true
                message = res.getString(R.string.add_show_asked, result.host)
            }
            is AddResult.Failed -> message = ShowText.addFailure(res, result.reason)
        }
    }

    /** The show added, or already there: the password is emptied and its screen opens. */
    private fun finish(itemId: String) {
        password = ""
        onShow(itemId)
    }
}

/**
 * "Add podcast or blog" (feature 005 T083, FR-010–FR-014, FR-072): an address field, progress while
 * MeTime reads it, then the show, the feeds a page announces to choose from, or a plain message
 * saying what went wrong and what to try. Closing the sheet cancels a read in progress.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddShowSheet(
    core: AppCore,
    request: AddShowRequest,
    onShow: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    // The address outlives a rotation (never the password); "Follow"'s read is started once.
    var savedAddress by rememberSaveable(request) { mutableStateOf(request.address.orEmpty()) }
    var followed by rememberSaveable(request) { mutableStateOf(false) }
    val state = remember(request) { AddShowState(core, scope, res, onShow, savedAddress) }
    LaunchedEffect(state) { snapshotFlow { state.address }.collect { savedAddress = it } }
    val focus = remember { FocusRequester() }
    val close = {
        state.cancel()
        onDismiss()
    }
    LaunchedEffect(state) {
        // "Follow blog or podcast": its page's feed is read as the sheet opens (scenario 5.3).
        val initial = request.address
        if (initial != null && !followed) {
            followed = true
            state.add(initial)
        }
    }
    ModalBottomSheet(
        onDismissRequest = close,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        modifier = Modifier.testTag("add_show_sheet"),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = Tokens.Spacing.m, vertical = Tokens.Spacing.s),
            verticalArrangement = Arrangement.spacedBy(Tokens.Spacing.s),
        ) {
            // In the sheet's own window, once it's there.
            LaunchedEffect(Unit) { if (request.address == null) focus.requestFocus() }
            Text(stringResource(R.string.add_show), style = MaterialTheme.typography.titleLarge)
            AddressField(state, focus)
            SignInSection(state)
            AddProgress(state)
            if (state.found.isNotEmpty()) {
                FoundFeeds(
                    state.found,
                    enabled = !state.adding && state.signInReady,
                    onPick = { state.add(it.url) },
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(
                    onClick = close,
                    Modifier.testTag("add_show_cancel"),
                ) { Text(stringResource(R.string.cancel)) }
                Button(
                    onClick = { state.add(state.address) },
                    enabled = state.canAdd,
                    modifier = Modifier.testTag("add_show_confirm"),
                ) { Text(stringResource(R.string.add_show_confirm)) }
            }
        }
    }
}

@Composable
private fun AddressField(
    state: AddShowState,
    focus: FocusRequester,
) {
    OutlinedTextField(
        value = state.address,
        onValueChange = { state.address = it },
        label = { Text(stringResource(R.string.add_show_address)) },
        supportingText = { Text(stringResource(R.string.add_show_address_help)) },
        singleLine = true,
        keyboardOptions =
            KeyboardOptions(
                keyboardType = KeyboardType.Uri,
                autoCorrectEnabled = false,
                imeAction = ImeAction.Go,
            ),
        keyboardActions = KeyboardActions(onGo = { if (state.canAdd) state.add(state.address) }),
        modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag("add_show_address"),
    )
}

/** "This feed needs a sign-in": set up front, or when the feed asked (scenarios 2.1, 2.2). */
@Composable
private fun SignInSection(state: AddShowState) {
    // One control with its label, for TalkBack (invariant 18).
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(value = state.needsSignIn, role = Role.Switch, onValueChange = state::setSignIn)
            .testTag("add_show_needs_sign_in"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.add_show_needs_sign_in), Modifier.weight(1f))
        Switch(checked = state.needsSignIn, onCheckedChange = null)
    }
    if (!state.needsSignIn) return
    SignInFields(
        state.username,
        { state.username = it },
        state.password,
        { state.password = it },
        Modifier.fillMaxWidth(),
    )
    val host = state.signInHost
    Text(
        if (host !=
            null
        ) {
            stringResource(R.string.add_show_sign_in_host, host)
        } else {
            stringResource(R.string.add_show_sign_in_help)
        },
        style = MaterialTheme.typography.bodySmall,
    )
}

@Composable
private fun AddProgress(state: AddShowState) {
    if (state.adding) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(Tokens.Spacing.s),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Text(stringResource(R.string.add_show_reading))
        }
    }
    state.message?.let {
        Text(
            it,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("add_show_message"),
        )
    }
}

/** The feeds a page announces (research R6). */
@Composable
private fun FoundFeeds(
    found: List<FoundFeed>,
    enabled: Boolean,
    onPick: (FoundFeed) -> Unit,
) {
    Text(stringResource(R.string.add_show_choose), style = MaterialTheme.typography.titleSmall)
    for (feed in found) {
        Column(
            Modifier
                .fillMaxWidth()
                .clickable(enabled = enabled) { onPick(feed) }
                .padding(vertical = Tokens.Spacing.xs)
                .testTag("found_feed"),
        ) {
            Text(feed.title ?: feed.url)
            if (feed.title != null) Text(feed.url, style = MaterialTheme.typography.bodySmall)
        }
    }
}

private const val TAG = "MeTime"
