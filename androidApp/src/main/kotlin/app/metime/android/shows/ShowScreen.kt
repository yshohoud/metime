package app.metime.android.shows

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.metime.android.R
import app.metime.android.open.Browsers
import app.metime.android.player.PlayerArtwork
import app.metime.android.shell.AppSession
import app.metime.android.theme.Tokens
import app.metime.core.playlists.PlaylistTarget
import app.metime.core.shows.Episode
import app.metime.core.shows.Show

/**
 * A podcast's or blog's screen (feature 005 T084, FR-030–FR-033): its header, then its episodes
 * newest first, a page at a time, straight from the library (FR-031). Opening it asks the core for
 * a check; pulling down asks again. Changes from a check show as they're saved. Back returns to the
 * Library.
 */
@Composable
fun ShowScreen(
    session: AppSession,
    route: ShowRoute,
    onBack: () -> Unit,
) {
    val res = LocalResources.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state =
        remember(route.itemId) {
            ShowScreenState(session, route.itemId, scope, res, SnackbarHostState()) {
                Browsers.open(context, Uri.parse(it))
            }
        }
    BackHandler(onBack = onBack)
    LaunchedEffect(state) {
        state.watch(route.signIn)
    }
    // Asked for once: a rotation doesn't open the sign-in again (US6 review).
    LaunchedEffect(route) { if (route.signIn) session.showRoute.value = route.copy(signIn = false) }
    // The reader goes with the screen (a rotation, Back): its reading is recorded, not lost.
    DisposableEffect(state) { onDispose { state.closeReader() } }
    LaunchedEffect(state) { state.watchStatus() }
    ShowScaffold(
        state,
        onBack,
        onAddToPlaylist =
            { episode: Episode -> session.addToPlaylist.value = PlaylistTarget.Episode(episode.id) }
                .takeIf { session.core.supportsPlaylists },
    )
    ShowDialogs(session, state)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShowScaffold(
    state: ShowScreenState,
    onBack: () -> Unit,
    /** Feature 006: "Add to playlist" on an episode; null where playlists are off. */
    onAddToPlaylist: ((Episode) -> Unit)?,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(state.show?.title.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack, Modifier.testTag("show_back")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                    }
                },
                actions = {
                    state.show?.let {
                        ShowSettings(
                            it,
                            onRefresh = state::refresh,
                            onSignIn = { state.signingIn = true },
                            onRemove = { state.confirmsRemove = true },
                        )
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(state.snackbars) },
        modifier = Modifier.testTag("show_screen"),
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = state.refreshing,
            onRefresh = state::refresh,
            modifier = Modifier.padding(padding).fillMaxSize(),
        ) {
            val show = state.show
            when {
                show != null ->
                    EpisodeList(
                        state,
                        show,
                        onAddToPlaylist = onAddToPlaylist,
                    )
                state.loaded ->
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(stringResource(R.string.show_gone), Modifier.testTag("show_gone"))
                    }
                else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            }
        }
    }
}

@Composable
private fun EpisodeList(
    state: ShowScreenState,
    show: Show,
    /** Feature 006: "Add to playlist" on an episode (FR-010); null where playlists are off. */
    onAddToPlaylist: ((Episode) -> Unit)?,
) {
    val res = LocalResources.current
    val episodes = state.episodes
    LazyColumn(Modifier.fillMaxSize().testTag("episode_list")) {
        item(key = "header") { ShowHeader(show, ShowText.status(res, show, state.status, state.now)) }
        if (show.needsSignIn) item(key = "sign_in") { SignInBanner(show) { state.signingIn = true } }
        items(episodes, key = { it.id }) { episode ->
            EpisodeRow(
                episode = episode,
                isBlog = state.isBlog,
                onPlay = { state.play(episode) },
                onFinished = { state.setFinished(episode, it) },
                onNotes = if (state.hasNotes(episode)) ({ state.notes(episode) }) else null,
                onAddToPlaylist = onAddToPlaylist?.let { add -> { add(episode) } },
            )
            HorizontalDivider()
            if (episode.id == episodes.lastOrNull()?.id) LaunchedEffect(episode.id) { state.loadMore() }
        }
        if (show.olderNotKept && state.nextOffset == null && !state.loadingMore) {
            item(key = "older") {
                Text(
                    stringResource(R.string.show_older_not_kept),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(Tokens.Spacing.m).testTag("older_not_kept"),
                )
            }
        }
    }
}

/** The sign-in dialog, "Remove the sign-in?", and the reader. */
@Composable
private fun ShowDialogs(
    session: AppSession,
    state: ShowScreenState,
) {
    val show = state.show
    if (state.signingIn && show != null) {
        SignInDialog(session.core, show.itemId, show.feedHost) { state.signingIn = false }
    }
    if (state.confirmsRemove) {
        RemoveSignIn(
            onConfirm = state::removeSignIn,
            onDismiss = { state.confirmsRemove = false },
        )
    }
    state.reading?.let { target -> ReaderScreen(target.page, target.session, onClose = state::closeReader) }
}

/** The show's sign-in settings: change it, or remove it (FR-022). */
@Composable
private fun ShowSettings(
    show: Show,
    /** Pull to refresh's equal, for TalkBack and keyboards (US6 review). */
    onRefresh: () -> Unit,
    onSignIn: () -> Unit,
    onRemove: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, Modifier.testTag("show_settings")) {
            Icon(Icons.Filled.MoreVert, stringResource(R.string.show_settings))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.show_refresh)) },
                onClick = {
                    open = false
                    onRefresh()
                },
                modifier = Modifier.testTag("show_settings_refresh"),
            )
            DropdownMenuItem(
                text = {
                    Text(
                        stringResource(if (show.hasCredentials) R.string.sign_in_change else R.string.menu_sign_in),
                    )
                },
                onClick = {
                    open = false
                    onSignIn()
                },
                modifier = Modifier.testTag("show_settings_sign_in"),
            )
            if (show.hasCredentials) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.sign_in_remove)) },
                    onClick = {
                        open = false
                        onRemove()
                    },
                    modifier = Modifier.testTag("show_settings_remove"),
                )
            }
        }
    }
}

@Composable
private fun RemoveSignIn(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.sign_in_remove_title)) },
        text = { Text(stringResource(R.string.sign_in_remove_text)) },
        confirmButton = {
            TextButton(onClick = onConfirm, Modifier.testTag("remove_sign_in_confirm")) {
                Text(stringResource(R.string.sign_in_remove), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** "Sign-in failed" or "needs a sign-in", with the way to fix it (scenario 2.4, FR-022). */
@Composable
private fun SignInBanner(
    show: Show,
    onSignIn: () -> Unit,
) {
    Column(
        Modifier
            .padding(horizontal = Tokens.Spacing.m, vertical = Tokens.Spacing.xs)
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(Tokens.Radius.m))
            .padding(Tokens.Spacing.m)
            .testTag("sign_in_banner"),
        verticalArrangement = Arrangement.spacedBy(Tokens.Spacing.xs),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(Tokens.Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Lock, contentDescription = null)
            Text(
                stringResource(
                    if (show.hasCredentials) R.string.show_sign_in_failed else R.string.sign_in_banner_needs,
                ),
                style = MaterialTheme.typography.titleMedium,
            )
        }
        Text(
            stringResource(
                if (show.hasCredentials) R.string.sign_in_banner_rejected else R.string.sign_in_banner_asks,
                show.feedHost,
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(onClick = onSignIn, Modifier.testTag("show_sign_in")) {
            Text(stringResource(if (show.hasCredentials) R.string.sign_in_update else R.string.sign_in))
        }
    }
}

/** Artwork, title, author, the description and the check status. */
@Composable
private fun ShowHeader(
    show: Show,
    statusText: String,
) {
    var expanded by remember(show.itemId) { mutableStateOf(false) }
    Column(Modifier.padding(Tokens.Spacing.m), verticalArrangement = Arrangement.spacedBy(Tokens.Spacing.s)) {
        Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Spacing.m)) {
            PlayerArtwork(show.keptPicturePath ?: show.artworkUrl, 96.dp)
            Column(verticalArrangement = Arrangement.spacedBy(Tokens.Spacing.xxs)) {
                Text(
                    show.title,
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.semantics { heading() },
                )
                show.author?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("show_status"),
                )
            }
        }
        show.descriptionText?.takeIf { it.isNotEmpty() }?.let { text ->
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = if (expanded) Int.MAX_VALUE else DESCRIPTION_LINES,
                overflow = TextOverflow.Ellipsis,
                modifier =
                    Modifier.clickable(
                        onClickLabel = stringResource(R.string.show_more_description).takeIf { !expanded },
                    ) { expanded = !expanded },
            )
        }
    }
}

private const val DESCRIPTION_LINES = 3
