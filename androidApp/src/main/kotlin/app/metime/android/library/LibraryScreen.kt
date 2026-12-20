package app.metime.android.library

import android.content.res.Resources
import android.os.Trace
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SnackbarVisuals
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemContentType
import androidx.paging.compose.itemKey
import app.metime.android.R
import app.metime.android.shell.AppSession
import app.metime.android.shows.AddShowRequest
import app.metime.android.shows.ShowRoute
import app.metime.android.theme.Tokens
import app.metime.core.capture.CaptureFailure
import app.metime.core.feed.ChangeResult
import app.metime.core.feed.DeleteResult
import app.metime.core.feed.FeedAvailability
import app.metime.core.feed.FeedItem
import app.metime.core.feed.LibraryFilter
import app.metime.core.feed.UndoResult
import app.metime.core.playlists.PlaylistTarget
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The Library (feature 002, US1): everything saved, newest first, as artwork-forward cards in an
 * adaptive grid: one column on phones, more on wider windows (FR-001–FR-003, FR-016). Pages come
 * from the core feed; the grid's place is kept by the session (FR-012) and survives live updates
 * by item key (FR-004).
 */
@Composable
fun LibraryScreen(session: AppSession) {
    val state = session.library
    val list = state.list
    val items = list.pages.collectAsLazyPagingItems()

    val now = LibraryRefreshes(session, state, list, items)
    var unavailableId by rememberSaveable { mutableStateOf<String?>(null) }

    val states = items.loadState
    val loaded = states.refresh is LoadState.NotLoading
    val nothingListed = loaded && items.itemCount == 0 && states.append.endOfPaginationReached
    if (nothingListed && !list.filter.isActive) {
        Box(Modifier.fillMaxSize()) {
            LibraryEmptyState()
            AddShowButton(session, Modifier.align(Alignment.BottomEnd))
        }
        return
    }
    // Errors are shown, never a blank or silently short list (research.md R11, Constitution XI).
    if (states.refresh is LoadState.Error && items.itemCount == 0) {
        Column(Modifier.fillMaxSize()) {
            // Kept while a filter is on, so it can still be turned off.
            if (list.filter.isActive) LibraryFilterBar(list.filter, onChange = state::show)
            FeedErrorScreen(onRetry = items::retry)
        }
        return
    }
    val partlyFailed = listOf(states.refresh, states.append, states.prepend).any { it is LoadState.Error }
    val snackbars = remember { SnackbarHostState() }
    val actions =
        CardActions(
            onDelete = rememberDelete(session, snackbars),
            onOpen = rememberOpen(session),
            onMarkFinished = rememberMarkFinished(session, snackbars),
            shows = rememberShowActions(session, snackbars),
        )
    ShowsOnScreen(session, list, items)
    OpenMessages(session, snackbars)
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            // Not while an unfiltered library is first read: it may turn out to be empty.
            if (items.itemCount > 0 || state.filtersUsed) LibraryFilterBar(list.filter, onChange = state::show)
            if (partlyFailed) FeedErrorBanner(onRetry = items::retry)
            if (nothingListed) {
                NoFilterMatches(onClear = { state.show(LibraryFilter.NONE) })
            } else {
                FeedGrid(session, list, items, now, actions) { unavailableId = it }
            }
        }
        AddShowButton(session, Modifier.align(Alignment.BottomEnd))
        // Above the add button, so it never covers a delete's Undo (US6 review); drawn last, on top.
        SnackbarHost(
            snackbars,
            Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = if (session.core.supportsShows) ADD_BUTTON_CLEARANCE else 0.dp)
                .testTag("library_snackbars"),
        )
    }
    UnavailableDialog(unavailableId, items) { unavailableId = null }
}

/**
 * Feature 003 US6 (FR-028–FR-031, research.md R10): Delete hides the item at once (the feed
 * reloads on the change) and offers Undo in a Snackbar for the accessibility-recommended time for
 * 10 s. Several deletes queue, each undoing its own item. A failure is said, never silent.
 */
@Composable
private fun rememberDelete(
    session: AppSession,
    snackbars: SnackbarHostState,
): (FeedItem) -> Unit {
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    val accessibility = LocalContext.current.getSystemService(AccessibilityManager::class.java)
    val offerMillis =
        accessibility
            ?.getRecommendedTimeoutMillis(
                UNDO_MILLIS,
                AccessibilityManager.FLAG_CONTENT_TEXT or AccessibilityManager.FLAG_CONTENT_CONTROLS,
            )?.toLong() ?: UNDO_MILLIS.toLong()
    return { item ->
        scope.launch {
            val deleted =
                try {
                    session.core.items.delete(item.id)
                } catch (_: IllegalStateException) {
                    // The library closed meanwhile (a restart or erase): said, never a crash (CLEANUP).
                    DeleteResult.Failed(CaptureFailure.STORAGE_ERROR)
                }
            when (deleted) {
                DeleteResult.Deleted -> offerUndo(session, snackbars, res, item, offerMillis)
                DeleteResult.NotFound -> Unit // Already gone (deleted elsewhere).
                is DeleteResult.Failed ->
                    snackbars.showSnackbar(
                        res.getString(
                            if (deleted.reason ==
                                CaptureFailure.OUT_OF_SPACE
                            ) {
                                R.string.delete_out_of_space
                            } else {
                                R.string.delete_failed
                            },
                        ),
                    )
            }
        }
    }
}

private suspend fun offerUndo(
    session: AppSession,
    snackbars: SnackbarHostState,
    res: Resources,
    item: FeedItem,
    offerMillis: Long,
) {
    // This delete's own offer: its time starts when it appears (a queued one waits behind another),
    // and only it is dismissed when that time is up (batch 8 review).
    val offer = UndoOffer(res.getString(R.string.item_deleted, CardText.title(res, item)), res.getString(R.string.undo))
    val undone =
        coroutineScope {
            val timeout =
                launch {
                    snapshotFlow { snackbars.currentSnackbarData }.first { it?.visuals === offer }
                    delay(offerMillis)
                    snackbars.currentSnackbarData?.takeIf { it.visuals === offer }?.dismiss()
                }
            snackbars.showSnackbar(offer).also { timeout.cancel() }
        }
    val failed =
        undone == SnackbarResult.ActionPerformed &&
            try {
                session.core.items.undoDelete(item.id) is UndoResult.Failed
            } catch (_: IllegalStateException) {
                true // The library closed meanwhile (a restart or erase).
            }
    if (failed) {
        snackbars.showSnackbar(res.getString(R.string.undo_failed))
    }
}

/** One delete's Undo snackbar; compared by identity, so each offer is its own. */
private class UndoOffer(
    override val message: String,
    override val actionLabel: String,
) : SnackbarVisuals {
    override val withDismissAction = false
    override val duration = SnackbarDuration.Indefinite
}

/**
 * Keeps the list current without moving it (FR-004, FR-012), only while the app is in the
 * foreground and the Library on screen (contract): reloads on changes to items or notes, and on
 * coming back (to the Library or the app), since changes made meanwhile weren't watched. Every
 * reload keeps the item at the top of the screen at the top. Returns the time by the core's clock,
 * ticking each minute, so labels like "Saved 2 min ago" stay true without re-reading anything.
 */
@Composable
private fun LibraryRefreshes(
    session: AppSession,
    state: LibraryState,
    list: LibraryList,
    items: LazyPagingItems<FeedItem>,
): Long {
    fun firstVisible() =
        list.grid.firstVisibleItemIndex
            .takeIf { it < items.itemCount }
            ?.let { items.peek(it)?.cursor }
    var now by remember { mutableLongStateOf(session.core.nowMillis()) }
    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(list, items, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (list.wasShown) list.refresh(firstVisible())
            list.wasShown = true
            launch {
                while (true) {
                    now = session.core.nowMillis()
                    delay(LABEL_TICK_MS)
                }
            }
            state.feed.changes.collect { list.refresh(firstVisible()) }
        }
    }
    // SC-001: time from opening the Library to its first cards, for the scroll benchmark (T032).
    // Begun once per session, ended when the first cards are composed.
    LaunchedEffect(state) {
        if (!state.firstPageTraceStarted) {
            state.firstPageTraceStarted = true
            Trace.beginAsyncSection(FIRST_PAGE_TRACE, 0)
        }
    }
    val shown = items.itemCount > 0
    LaunchedEffect(state, shown) {
        if (shown && !state.firstPageShown) {
            state.firstPageShown = true
            Trace.endAsyncSection(FIRST_PAGE_TRACE, 0)
        }
    }
    return now
}

@Composable
private fun FeedGrid(
    session: AppSession,
    list: LibraryList,
    items: LazyPagingItems<FeedItem>,
    now: Long,
    actions: CardActions,
    onUnavailable: (String) -> Unit,
) {
    LazyVerticalGrid(
        columns = LibraryColumns,
        state = list.grid,
        contentPadding =
            PaddingValues(
                start = Tokens.Spacing.m,
                top = Tokens.Spacing.xs,
                end = Tokens.Spacing.m,
                // The last card can scroll clear of the add button.
                bottom = Tokens.Spacing.m + if (session.core.supportsShows) ADD_BUTTON_CLEARANCE else 0.dp,
            ),
        horizontalArrangement = Arrangement.spacedBy(Tokens.Spacing.m),
        verticalArrangement = Arrangement.spacedBy(Tokens.Spacing.m),
        modifier = Modifier.fillMaxSize().testTag("library_feed"),
    ) {
        items(
            count = items.itemCount,
            key = items.itemKey { it.listKey },
            contentType = items.itemContentType { "card" },
        ) { index ->
            items[index]?.let { item ->
                LibraryCard(
                    item = item,
                    pictures = session.pictures.imageLoader,
                    colors = session.core.cardColors,
                    now = now,
                    onUnavailable = { onUnavailable(it.id) },
                    onPictureNotKept = { session.keepShownPicture(it) },
                    onDelete = actions.onDelete,
                    onOpen = actions.onOpen,
                    onMarkFinished = actions.onMarkFinished,
                    shows = actions.shows,
                    onAddToPlaylist =
                        { item: FeedItem -> session.addToPlaylist.value = PlaylistTarget.Item(item.id) }
                            .takeIf { session.core.supportsPlaylists },
                )
            }
        }
    }
}

@Composable
private fun UnavailableDialog(
    unavailableId: String?,
    items: LazyPagingItems<FeedItem>,
    onDismiss: () -> Unit,
) {
    val shownUnavailable =
        unavailableId?.let { id -> items.itemSnapshotList.items.firstOrNull { it.id == id } }
    val reason = (shownUnavailable?.availability as? FeedAvailability.Unavailable)?.reason
    if (reason != null) {
        val res = LocalResources.current
        AlertDialog(
            onDismissRequest = onDismiss,
            confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ok)) } },
            title = { Text(stringResource(R.string.unavailable_title)) },
            text = { Text(CardText.unavailableReason(res, reason)) },
            modifier = Modifier.testTag("dialog_unavailable"),
        )
    }
}

/** What a card can do besides explaining why it's unavailable. */
private class CardActions(
    val onDelete: (FeedItem) -> Unit,
    val onOpen: ((FeedItem) -> Unit)?,
    val onMarkFinished: (FeedItem, Boolean) -> Unit,
    val shows: ShowCardActions?,
)

/** Feature 005: "Add item" (FR-010), on the Library whether or not it's empty. */
@Composable
private fun AddShowButton(
    session: AppSession,
    modifier: Modifier,
) {
    if (!session.core.supportsShows) return
    val label = stringResource(R.string.add_item)
    ExtendedFloatingActionButton(
        onClick = { session.addShow.value = AddShowRequest() },
        icon = { Icon(Icons.Filled.Add, contentDescription = null) },
        // The label is the button's own: this button doesn't merge its text (invariant 18).
        text = { Text(label, Modifier.clearAndSetSemantics {}) },
        modifier = modifier.padding(Tokens.Spacing.m).semantics { contentDescription = label }.testTag("add_show"),
    )
}

/** Feature 005: a show card's "Mark all as seen" and "Sign in…", and "Follow blog or podcast" on a page. */
@Composable
private fun rememberShowActions(
    session: AppSession,
    snackbars: SnackbarHostState,
): ShowCardActions? {
    if (!session.core.supportsShows) return null
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    return remember(session) {
        ShowCardActions(
            onMarkAllSeen = { item ->
                scope.launch {
                    val result =
                        try {
                            session.core.shows.markAllSeen(item.id)
                        } catch (_: IllegalStateException) {
                            null // The library closed meanwhile (a restart or erase).
                        }
                    if (result == null || result is ChangeResult.Failed) {
                        snackbars.showSnackbar(res.getString(R.string.mark_all_seen_failed))
                    }
                }
            },
            onSignIn = { item -> session.showRoute.value = ShowRoute(item.id, signIn = true) },
            onFollow = { item -> item.followableFeed?.let { session.addShow.value = AddShowRequest(it) } },
        )
    }
}

/**
 * Feature 005 (T088, research R11): the shows on screen or near it are checked when they're due,
 * and their new counts update in place as the checks save.
 */
@OptIn(FlowPreview::class)
@Composable
private fun ShowsOnScreen(
    session: AppSession,
    list: LibraryList,
    items: LazyPagingItems<FeedItem>,
) {
    if (!session.core.supportsShows) return
    // Restarted each time MeTime comes back: the same cards may be due by now (scenario 4.2).
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(list, items, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { reportShowing(session, list, items) }
    }
}

private suspend fun reportShowing(
    session: AppSession,
    list: LibraryList,
    items: LazyPagingItems<FeedItem>,
) {
    snapshotFlow {
        val visible = list.grid.layoutInfo.visibleItemsInfo
        val first = (visible.minOfOrNull { it.index } ?: 0) - NEAR_ITEMS
        val last = (visible.maxOfOrNull { it.index } ?: -1) + NEAR_ITEMS
        (first.coerceAtLeast(0)..last.coerceAtMost(items.itemCount - 1))
            .mapNotNull { index -> items.peek(index)?.takeIf { it.show != null }?.id }
            .toSet()
    }.distinctUntilChanged()
        .debounce(SHOWING_DEBOUNCE_MS)
        .collect { session.core.feedChecks.libraryShowing(it) }
}

private const val LABEL_TICK_MS = 60_000L

/** The add button's height and margins: content and messages stay clear of it. */
private val ADD_BUTTON_CLEARANCE = 88.dp

/** Shows this many cards past the screen's edges count as near (research R11). */
private const val NEAR_ITEMS = 4
private const val SHOWING_DEBOUNCE_MS = 300L

/** Undo is offered for 10 s, longer when accessibility settings ask for more time (research.md R10). */
private const val UNDO_MILLIS = 10_000

/** Trace section measured by LibraryScrollBenchmark (SC-001). */
const val FIRST_PAGE_TRACE = "LibraryFirstPage"

/** Cards are at least 320 dp wide: a phone gets one column, wider windows more (research.md R4). */
val LibraryColumns = GridCells.Adaptive(320.dp)
