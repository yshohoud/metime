package app.metime.android.playlists

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.style.TextOverflow
import app.metime.android.R
import app.metime.android.shell.AppSession
import app.metime.android.shell.EmptyState
import app.metime.android.theme.Tokens
import app.metime.core.playlists.PlayStep
import app.metime.core.playlists.PlaylistEntryInfo
import app.metime.core.playlists.PlaylistMoveResult
import app.metime.core.playlists.PlaylistPlayResult
import app.metime.core.playlists.PlaylistRemoveResult
import app.metime.core.playlists.PlaylistSummary
import app.metime.core.playlists.PlaylistUndoResult
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * One playlist (Story 1 scenario 6, FR-040): its entries in order with finished marks, Play (or
 * Continue) and "Play from the beginning", and per entry: play from here, move (drag, or the menu
 * and TalkBack's actions, FR-030) and remove with Undo (FR-031). Rename and Delete in the top bar.
 */
@Composable
fun PlaylistScreen(
    session: AppSession,
    playlistId: String,
    onBack: () -> Unit,
    host: PlaylistsHost,
) {
    val core = session.core
    val summary by remember(core, playlistId) { core.playlists.get(playlistId) }.collectAsState(initial = null)
    val playing by core.playlistPlayback.state.collectAsState()
    val entries = rememberEntries(session, playlistId)
    val snackbars = host.snackbars
    val actions = host.actions
    val entryActions = rememberEntryActions(session, playlistId, snackbars, host.scope)
    BackHandler(onBack = onBack)
    Box(Modifier.fillMaxSize().testTag("playlist_screen")) {
        val playlist = summary
        Column(Modifier.fillMaxSize()) {
            TopRow(
                playlist,
                onBack,
                onRename = { actions.renaming = playlist },
                onDelete = { playlist?.let(actions.delete) },
            )
            val live = playing?.takeIf { it.playlistId == playlistId }
            if (live?.waitsForNext() == true) {
                ContinueBanner(handedOff = live.handedOff, onNext = { session.launch { playlistPlayback.next() } })
            }
            val list = entries.list
            when {
                playlist == null || list == null -> Unit
                entries.failed && list.isEmpty() ->
                    Text(
                        stringResource(R.string.playlist_load_failed),
                        modifier = Modifier.padding(Tokens.Spacing.m).testTag("playlist_load_failed"),
                    )
                list.isEmpty() ->
                    EmptyState(
                        tag = "empty_playlist",
                        illustration = R.drawable.illustration_playlists,
                        headline = stringResource(R.string.playlist_empty_headline),
                        body = stringResource(R.string.playlist_empty_body),
                        nextStep = stringResource(R.string.playlist_empty_next),
                    )
                else ->
                    EntryList(
                        playlist,
                        list,
                        playingEntry = live?.entryId,
                        actions = entryActions,
                        onEnd = entries::more,
                        header = { PlayButtons(session, playlist, snackbars) },
                    )
            }
        }
    }
    actions.renaming?.let { playlist -> RenameDialog(core, playlist) { actions.renaming = null } }
}

@Composable
private fun TopRow(
    playlist: PlaylistSummary?,
    onBack: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Row(
        // Below the status bar: the app draws edge to edge.
        Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(horizontal = Tokens.Spacing.xs, vertical = Tokens.Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack, modifier = Modifier.testTag("playlist_back")) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.playlist_back))
        }
        Column(Modifier.weight(1f)) {
            Text(
                playlist?.name.orEmpty(),
                style = MaterialTheme.typography.headlineSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() }.testTag("playlist_title"),
            )
            playlist?.let {
                Text(
                    playlistDetails(it),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Box {
            IconButton(onClick = { menu = true }, modifier = Modifier.testTag("playlist_menu")) {
                Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.playlist_menu))
            }
            RowMenu(
                menu,
                listOf(
                    RowAction(
                        stringResource(R.string.playlist_rename),
                        Icons.Outlined.Edit,
                        "menu_playlist_rename",
                        onRename,
                    ),
                    RowAction(
                        stringResource(R.string.playlist_delete),
                        Icons.Outlined.Delete,
                        "menu_playlist_delete",
                        onDelete,
                    ),
                ),
            ) { menu = false }
        }
    }
}

/** After a hand-off to another app or an opened page: the playlist waits here for Next (FR-041). */
@Composable
private fun ContinueBanner(
    handedOff: Boolean,
    onNext: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.fillMaxWidth().padding(horizontal = Tokens.Spacing.m, vertical = Tokens.Spacing.xs),
        shape = MaterialTheme.shapes.medium,
    ) {
        Row(
            Modifier.padding(start = Tokens.Spacing.m, end = Tokens.Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(if (handedOff) R.string.playlist_waiting else R.string.playlist_next_when_ready),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            Button(
                onClick = onNext,
                modifier = Modifier.padding(vertical = Tokens.Spacing.xs).testTag("playlist_continue_next"),
            ) {
                Text(stringResource(R.string.playlist_continue_next))
            }
        }
    }
}

/** Play or Continue, and "Play from the beginning"; only the latter once everything is finished (FR-040). */
@Composable
private fun PlayButtons(
    session: AppSession,
    playlist: PlaylistSummary,
    snackbars: SnackbarHostState,
) {
    val res = LocalResources.current
    val scope = rememberCoroutineScope()

    fun play(fromBeginning: Boolean) {
        scope.launch {
            val result = playlistCall { session.core.playlistPlayback.play(playlist.id, fromBeginning = fromBeginning) }
            playMessage(result)?.let { snackbars.showSnackbar(res.getString(it)) }
        }
    }
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = Tokens.Spacing.m, vertical = Tokens.Spacing.s),
        horizontalArrangement = Arrangement.spacedBy(Tokens.Spacing.s),
        verticalArrangement = Arrangement.spacedBy(Tokens.Spacing.s),
    ) {
        if (!playlist.allFinished) {
            Button(onClick = { play(false) }, modifier = Modifier.testTag("playlist_play")) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null)
                Text(
                    stringResource(if (playlist.hasResumePlace) R.string.playlist_continue else R.string.playlist_play),
                )
            }
            OutlinedButton(onClick = { play(true) }, modifier = Modifier.testTag("playlist_play_from_beginning")) {
                Icon(Icons.Outlined.Replay, contentDescription = null)
                Text(stringResource(R.string.playlist_play_from_beginning))
            }
        } else {
            FilledTonalButton(onClick = { play(true) }, modifier = Modifier.testTag("playlist_play_from_beginning")) {
                Icon(Icons.Outlined.Replay, contentDescription = null)
                Text(stringResource(R.string.playlist_play_from_beginning))
            }
        }
    }
}

internal fun playMessage(result: PlaylistPlayResult?): Int? =
    when (result) {
        PlaylistPlayResult.Started, PlaylistPlayResult.Empty -> null
        PlaylistPlayResult.AllFinished -> R.string.playlist_all_finished
        PlaylistPlayResult.NothingPlayable -> R.string.playlist_nothing_playable
        PlaylistPlayResult.NotFound, is PlaylistPlayResult.Failed, null -> R.string.playlist_change_failed
    }

/** The loaded entries, read again (as far as loaded) whenever the playlist or what it shows changes. */
private class Entries {
    var list by mutableStateOf<List<PlaylistEntryInfo>?>(null)
    var nextAfter: Long? = null
    var wanted by mutableIntStateOf(PAGE)

    /** The last read failed: said, rather than looking empty. */
    var failed by mutableStateOf(false)

    fun more() {
        if (nextAfter != null) wanted = (list?.size ?: 0) + PAGE
    }
}

@Composable
private fun rememberEntries(
    session: AppSession,
    playlistId: String,
): Entries {
    val core = session.core
    val entries = remember(playlistId) { Entries() }
    LaunchedEffect(core, playlistId) {
        val changes = core.playlists.entriesFlow(playlistId)
        kotlinx.coroutines.flow
            .combine(changes, snapshotFlow { entries.wanted }) { _, wanted -> wanted }
            .collect { wanted ->
                val loaded = mutableListOf<PlaylistEntryInfo>()
                var failed = false
                var after: Long? = null
                do {
                    val page = playlistCall { core.playlists.entries(playlistId, after, PAGE) }
                    if (page == null) {
                        failed = true
                        break
                    }
                    loaded += page.entries
                    after = page.nextAfter
                } while (after != null && loaded.size < wanted)
                entries.failed = failed
                entries.list = loaded
                entries.nextAfter = after
            }
    }
    return entries
}

/** What an entry's menu and TalkBack actions do. */
internal class EntryActions(
    val playFrom: (PlaylistEntryInfo) -> Unit,
    val move: (PlaylistEntryInfo, Int) -> Unit,
    val remove: (PlaylistEntryInfo) -> Unit,
)

@Composable
private fun rememberEntryActions(
    session: AppSession,
    playlistId: String,
    snackbars: SnackbarHostState,
    /** The Playlists area's: an Undo outlives this screen (Back right after a removal). */
    scope: kotlinx.coroutines.CoroutineScope,
): EntryActions {
    val res = LocalResources.current
    val offerMillis = rememberUndoMillis()
    val core = session.core
    return remember(core, playlistId) {
        EntryActions(
            playFrom = { entry ->
                scope.launch {
                    val result = playlistCall { core.playlistPlayback.play(playlistId, fromEntryId = entry.id) }
                    playMessage(result)?.let { snackbars.showSnackbar(res.getString(it)) }
                }
            },
            move = { entry, toIndex ->
                scope.launch {
                    if (playlistCall {
                            core.playlists.move(
                                playlistId,
                                entry.id,
                                toIndex,
                            )
                        } !is PlaylistMoveResult.Moved
                    ) {
                        snackbars.showSnackbar(res.getString(R.string.playlist_change_failed))
                    }
                }
            },
            remove = { entry ->
                scope.launch {
                    when (val removed = playlistCall { core.playlists.remove(playlistId, entry.id) }) {
                        is PlaylistRemoveResult.Removed ->
                            offerUndo(
                                snackbars,
                                res.getString(R.string.playlist_removed),
                                res.getString(R.string.undo),
                                res.getString(R.string.undo_failed),
                                offerMillis,
                            ) {
                                playlistCall {
                                    core.playlists.undoRemove(
                                        removed.token,
                                    )
                                } is PlaylistUndoResult.Restored
                            }
                        PlaylistRemoveResult.NotFound -> Unit
                        else -> snackbars.showSnackbar(res.getString(R.string.playlist_change_failed))
                    }
                }
            },
        )
    }
}

@Composable
private fun EntryList(
    playlist: PlaylistSummary,
    list: List<PlaylistEntryInfo>,
    playingEntry: String?,
    actions: EntryActions,
    onEnd: () -> Unit,
    header: @Composable () -> Unit,
) {
    val state = rememberLazyListState()
    LaunchedEffect(state, list.size) {
        snapshotFlow {
            state.layoutInfo.visibleItemsInfo
                .lastOrNull()
                ?.index ?: 0
        }.distinctUntilChanged()
            .collect { if (it >= list.size - LOAD_AHEAD) onEnd() }
    }
    var dragging by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val haptics = LocalHapticFeedback.current
    LazyColumn(
        state = state,
        contentPadding = PaddingValues(bottom = Tokens.Spacing.xxl),
        modifier = Modifier.fillMaxSize().testTag("playlist_entries"),
    ) {
        item(key = "header") { header() }
        entryItems(
            list,
            playlist.entryCount,
            playingEntry,
            actions,
            dragging,
            dragOffset,
            onDragStart = { entry ->
                if (dragging == null) {
                    dragging = entry.id
                    dragOffset = 0f
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                }
            },
            onDrag = { entry, delta -> if (dragging == entry.id) dragOffset += delta },
            onDragEnd = { entry ->
                if (dragging == entry.id) {
                    val from = list.indexOfFirst { it.id == entry.id }
                    val rows =
                        state.layoutInfo.visibleItemsInfo.mapNotNull { info ->
                            val index = list.indexOfFirst { it.id == info.key }
                            if (index < 0) null else PlaylistDropRow(index, info.offset, info.size)
                        }
                    val to = playlistDropIndex(rows, from, dragOffset)
                    dragging = null
                    dragOffset = 0f
                    if (from >= 0 && to != from) actions.move(entry, to)
                }
            },
            onDragStopped = { entry ->
                if (dragging == entry.id) {
                    dragging = null
                    dragOffset = 0f
                }
            },
        )
    }
}

internal const val PAGE = 100

/** The next page loads this many rows before the end. */
private const val LOAD_AHEAD = 25

/** A hand-off or an opened page: the playlist waits for Next (FR-041). */
internal fun app.metime.core.playlists.PlayThrough.waitsForNext(): Boolean =
    step != PlayStep.Ended && (handedOff || step is PlayStep.OpenAndWait)
