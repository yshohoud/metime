package app.metime.android.playlists

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.metime.android.R
import app.metime.android.library.CardText
import app.metime.android.player.PlayerArtwork
import app.metime.android.shell.AppSession
import app.metime.android.theme.Tokens
import app.metime.core.AppCore
import app.metime.core.feed.ItemLength
import app.metime.core.playlists.PlaylistDeleteResult
import app.metime.core.playlists.PlaylistRenameResult
import app.metime.core.playlists.PlaylistSummary
import app.metime.core.playlists.PlaylistUndoResult
import kotlinx.coroutines.launch

/**
 * The Playlists tab (FR-002): live playlists, most recently changed first, each with its name,
 * count, total length and first picture, and "New playlist". With none, the area's empty state.
 * A tap opens a playlist; a long press (or TalkBack's actions) renames or deletes it.
 */
@Composable
fun PlaylistsScreen(
    session: AppSession,
    host: PlaylistsHost,
) {
    val core = session.core
    val playlists by remember(core) { core.playlists.list() }.collectAsState(initial = null)
    var creating by remember { mutableStateOf(false) }
    val actions = host.actions
    Box(Modifier.fillMaxSize()) {
        val list = playlists
        when {
            list == null -> Unit // Read in a moment; nothing flashes.
            list.isEmpty() -> PlaylistsEmptyState()
            else ->
                LazyColumn(
                    // Below the status bar (the app draws edge to edge); rows still scroll under it.
                    contentPadding =
                        PaddingValues(
                            top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + Tokens.Spacing.s,
                            bottom = FAB_CLEARANCE,
                        ),
                    modifier = Modifier.fillMaxSize().testTag("playlists_list"),
                ) {
                    items(list, key = { it.id }) { playlist ->
                        PlaylistRow(
                            playlist,
                            onOpen = { session.playlistRoute.value = playlist.id },
                            onRename = { actions.renaming = playlist },
                            onDelete = { actions.delete(playlist) },
                        )
                    }
                }
        }
        val newLabel = stringResource(R.string.playlist_new)
        ExtendedFloatingActionButton(
            onClick = { creating = true },
            icon = { Icon(Icons.Filled.Add, contentDescription = null) },
            // The label is the button's own, so it's read once and kept when the text is laid out away.
            text = { Text(newLabel, Modifier.clearAndSetSemantics {}) },
            modifier =
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(Tokens.Spacing.m)
                    .semantics { contentDescription = newLabel }
                    .testTag("playlist_new"),
        )
    }
    if (creating) {
        val res = LocalResources.current
        PlaylistNameDialog(
            title = stringResource(R.string.playlist_new),
            confirm = stringResource(R.string.playlist_create),
            initial = "",
            submit = { name ->
                when (val result = playlistCall { core.playlists.create(name) }) {
                    is app.metime.core.playlists.PlaylistCreateResult.Created -> null
                    else -> nameError(res, result)
                }
            },
            onDismiss = { creating = false },
        )
    }
    actions.renaming?.let { playlist -> RenameDialog(core, playlist) { actions.renaming = null } }
}

/** Rename (FR-003) and Delete with Undo (FR-003, Story 5), shared by the tab and the playlist screen. */
internal class PlaylistActions(
    val delete: (PlaylistSummary) -> Unit,
) {
    var renaming by mutableStateOf<PlaylistSummary?>(null)
}

@Composable
internal fun rememberPlaylistActions(
    core: AppCore,
    snackbars: SnackbarHostState,
    scope: kotlinx.coroutines.CoroutineScope,
    onDeleted: () -> Unit = {},
): PlaylistActions {
    val res = LocalResources.current
    val offerMillis = rememberUndoMillis()
    return remember(core, snackbars) {
        PlaylistActions { playlist ->
            scope.launch {
                when (playlistCall { core.playlists.delete(playlist.id) }) {
                    PlaylistDeleteResult.Deleted -> {
                        onDeleted()
                        offerUndo(
                            snackbars,
                            res.getString(R.string.playlist_deleted),
                            res.getString(R.string.undo),
                            res.getString(R.string.undo_failed),
                            offerMillis,
                        ) { playlistCall { core.playlists.undoDelete(playlist.id) } is PlaylistUndoResult.Restored }
                    }
                    PlaylistDeleteResult.NotFound -> Unit
                    else -> snackbars.showSnackbar(res.getString(R.string.playlist_change_failed))
                }
            }
        }
    }
}

@Composable
internal fun RenameDialog(
    core: AppCore,
    playlist: PlaylistSummary,
    onDone: () -> Unit,
) {
    val res = LocalResources.current
    PlaylistNameDialog(
        title = stringResource(R.string.playlist_rename),
        confirm = stringResource(R.string.playlist_save),
        initial = playlist.name,
        submit = { name ->
            when (playlistCall { core.playlists.rename(playlist.id, name) }) {
                PlaylistRenameResult.Renamed, PlaylistRenameResult.NotFound -> null
                PlaylistRenameResult.NameEmpty -> res.getString(R.string.playlist_name_empty)
                PlaylistRenameResult.NameTooLong -> res.getString(R.string.playlist_name_too_long)
                PlaylistRenameResult.NameTaken -> res.getString(R.string.playlist_name_taken)
                else -> res.getString(R.string.playlist_change_failed)
            }
        },
        onDismiss = onDone,
    )
}

/** "12 items · 1 h 20 min": the total only when every length is known (FR-002). */
@Composable
internal fun playlistDetails(playlist: PlaylistSummary): String {
    val res = LocalResources.current
    val count = pluralStringResource(R.plurals.playlist_entries, playlist.entryCount, playlist.entryCount)
    val total = playlist.totalSeconds?.let { CardText.spokenLength(res, ItemLength.Duration(it)) }
    return total?.let { stringResource(R.string.playlist_summary, count, it) } ?: count
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PlaylistRow(
    playlist: PlaylistSummary,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    var menu by remember(playlist.id) { mutableStateOf(false) }
    val details = playlistDetails(playlist)
    val open = stringResource(R.string.open_item)
    val menuActions =
        listOf(
            RowAction(stringResource(R.string.playlist_rename), Icons.Outlined.Edit, "menu_playlist_rename", onRename),
            RowAction(
                stringResource(R.string.playlist_delete),
                Icons.Outlined.Delete,
                "menu_playlist_delete",
                onDelete,
            ),
        )
    Box {
        Row(
            Modifier
                .fillMaxWidth()
                .combinedClickable(onClick = onOpen, onLongClick = { menu = true })
                .padding(horizontal = Tokens.Spacing.m, vertical = Tokens.Spacing.s)
                .clearAndSetSemantics {
                    contentDescription = "${playlist.name}, $details"
                    role = Role.Button
                    testTag = "playlist_${playlist.id}"
                    onClick(open) {
                        onOpen()
                        true
                    }
                    customActions =
                        menuActions.map { action ->
                            CustomAccessibilityAction(action.label) {
                                action.run()
                                true
                            }
                        }
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Tokens.Spacing.m),
        ) {
            PlayerArtwork(playlist.pictureAddress, 64.dp)
            Column(Modifier.weight(1f).widthIn(min = 0.dp)) {
                Text(
                    playlist.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    details,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        RowMenu(menu, menuActions) { menu = false }
    }
}

/** One action on a row's menu, also a TalkBack custom action. */
internal class RowAction(
    val label: String,
    val icon: ImageVector,
    val tag: String,
    val run: () -> Unit,
)

@Composable
internal fun RowMenu(
    open: Boolean,
    actions: List<RowAction>,
    onDismiss: () -> Unit,
) {
    DropdownMenu(expanded = open, onDismissRequest = onDismiss) {
        for (action in actions) {
            DropdownMenuItem(
                text = { Text(action.label) },
                leadingIcon = { Icon(action.icon, contentDescription = null) },
                onClick = {
                    onDismiss()
                    action.run()
                },
                modifier = Modifier.semantics { }.testTag(action.tag),
            )
        }
    }
}

/** Space under the list for the "New playlist" button. */
internal val FAB_CLEARANCE = 88.dp
