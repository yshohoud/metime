package app.metime.android.shows

import android.content.res.Resources
import android.database.SQLException
import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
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

/** "Add item"'s fields and its one add at a time; closing cancels a read in progress. */
@Stable
private class AddShowState(
    private val core: AppCore,
    private val scope: CoroutineScope,
    private val res: Resources,
    private val done: AddDone,
    /** "Follow blog or podcast": the page's feed is wanted, never the page. */
    private val following: Boolean,
    initialAddress: String,
) {
    var address by mutableStateOf(initialAddress)
        private set
    var adding by mutableStateOf(false)
        private set
    var found by mutableStateOf<List<FoundFeed>>(emptyList())
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var needsSignIn by mutableStateOf(false)
    var signInHost by mutableStateOf<String?>(null)
        private set

    /** Asked to pick a feed or sign in: the link itself can be saved instead. */
    var offersLink by mutableStateOf(false)
        private set
    var username by mutableStateOf("")
    var password by mutableStateOf("")

    /** What asked for the sign-in: the page, or a feed it announced, maybe on another host. */
    private var signInAddress: String? = null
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

    /** Another address: what the last one offered or asked for no longer applies. */
    fun editAddress(text: String) {
        if (text == address) return
        address = text
        found = emptyList()
        offersLink = false
        message = null
        if (signInHost != null) {
            signInHost = null
            signInAddress = null
            setSignIn(false)
        }
    }

    fun cancel() {
        job?.cancel()
        password = ""
    }

    fun add(text: String) {
        val credentials = if (needsSignIn && username.isNotEmpty()) Credentials(username, password) else null
        val asked = signInAddress
        val host = signInHost
        start {
            when {
                // The password typed is for what asked, never for the page that led there.
                credentials != null && asked != null && host != null ->
                    core.shows.follow(FoundFeed(null, asked), credentials, host)
                following -> core.shows.add(text, credentials)
                else -> core.addLink.add(text, credentials)
            }
        }
    }

    /** A feed the user picked: followed, whatever its address looks like. */
    fun follow(feed: FoundFeed) {
        val credentials = if (needsSignIn && username.isNotEmpty()) Credentials(username, password) else null
        val givenFor = signInHost ?: address
        start { core.shows.follow(feed, credentials, givenFor) }
    }

    fun saveLink() = start { core.addLink.saveLink(address) }

    private fun start(block: suspend () -> AddResult) {
        if (adding) return
        adding = true
        message = null
        job =
            scope.launch {
                val result =
                    try {
                        block()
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
            is AddResult.LinkSaved -> {
                password = ""
                done.onSaved(result.alreadySaved)
            }
            is AddResult.ChooseFeed -> {
                found = result.feeds
                offersLink = !following
            }
            is AddResult.NeedsSignIn -> {
                offersLink = !following
                signInHost = result.host
                signInAddress = result.address
                needsSignIn = true
                // Typed for another host, if at all.
                password = ""
                message = res.getString(R.string.add_show_asked, result.host)
            }
            is AddResult.Failed -> message = ShowText.addFailure(res, result.reason)
        }
    }

    /** The show added, or already there: the password is emptied and its screen opens. */
    private fun finish(itemId: String) {
        password = ""
        done.onShow(itemId)
    }
}

/** What "Add item" did: a show to open, or a link saved to the Library (or there already). */
class AddDone(
    val onShow: (itemId: String) -> Unit,
    val onSaved: (alreadySaved: Boolean) -> Unit,
)

/**
 * "Add item" (feature 005 T083, FR-010–FR-014, FR-072): a field for any link, progress while MeTime
 * reads it, then the link saved, the show, the feeds a page announces to choose from, or a plain
 * message saying what went wrong and what to try. Closing the sheet cancels a read in progress.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddShowSheet(
    core: AppCore,
    request: AddShowRequest,
    done: AddDone,
    onDismiss: () -> Unit,
    /** Feature 007: "Add music from a folder"; null where music folders are off. */
    onAddMusic: (() -> Unit)? = null,
) {
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    // The address outlives a rotation (never the password); "Follow"'s read is started once.
    var savedAddress by rememberSaveable(request) { mutableStateOf(request.address.orEmpty()) }
    var followed by rememberSaveable(request) { mutableStateOf(false) }
    val state = remember(request) { AddShowState(core, scope, res, done, request.address != null, savedAddress) }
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
        // The content pads itself for the navigation bar and keyboard (below); Material's own insets
        // padding would end the sheet above the gesture bar, leaving a sliver of backdrop there.
        contentWindowInsets = { WindowInsets(0) },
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
            val following = request.address != null
            Text(
                stringResource(if (following) R.string.menu_follow else R.string.add_item),
                style = MaterialTheme.typography.titleLarge,
            )
            AddressField(state, focus, if (following) R.string.add_show_address_help else R.string.add_item_help)
            SignInSection(state)
            AddProgress(state)
            AddChoices(state)
            AddButtons(state, onCancel = close)
            if (!following && onAddMusic != null) AddMusicEntry(onAddMusic)
        }
    }
}

/** Feature 007: music from a folder on the phone or its memory card (research R4). */
@Composable
private fun AddMusicEntry(onAddMusic: () -> Unit) {
    HorizontalDivider()
    OutlinedButton(
        onClick = onAddMusic,
        modifier = Modifier.fillMaxWidth().testTag("add_music_folder"),
    ) {
        Icon(Icons.Outlined.LibraryMusic, contentDescription = null)
        Text(stringResource(R.string.add_music_folder), Modifier.padding(start = Tokens.Spacing.s))
    }
    Text(
        stringResource(R.string.add_music_folder_help),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** The feeds to pick from, and saving the link itself instead. */
@Composable
private fun AddChoices(state: AddShowState) {
    if (state.found.isNotEmpty()) {
        FoundFeeds(
            state.found,
            enabled = !state.adding && state.signInReady,
            onPick = state::follow,
        )
    }
    if (state.offersLink) {
        TextButton(
            onClick = state::saveLink,
            enabled = !state.adding && state.address.isNotBlank(),
            modifier = Modifier.testTag("add_save_link"),
        ) { Text(stringResource(R.string.add_save_link)) }
    }
}

@Composable
private fun AddButtons(
    state: AddShowState,
    onCancel: () -> Unit,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        TextButton(
            onClick = onCancel,
            Modifier.testTag("add_show_cancel"),
        ) { Text(stringResource(R.string.cancel)) }
        Button(
            onClick = { state.add(state.address) },
            enabled = state.canAdd,
            modifier = Modifier.testTag("add_show_confirm"),
        ) { Text(stringResource(R.string.add_show_confirm)) }
    }
}

@Composable
private fun AddressField(
    state: AddShowState,
    focus: FocusRequester,
    @StringRes help: Int,
) {
    OutlinedTextField(
        value = state.address,
        onValueChange = state::editAddress,
        label = { Text(stringResource(R.string.add_item_link)) },
        supportingText = { Text(stringResource(help)) },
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
