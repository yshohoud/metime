package app.metime.android.library

import android.os.Trace
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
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
import app.metime.android.theme.Tokens
import app.metime.core.feed.FeedAvailability
import app.metime.core.feed.FeedItem
import kotlinx.coroutines.delay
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
    val items = state.pages.collectAsLazyPagingItems()

    val now = LibraryRefreshes(session, state, items)
    var unavailableId by rememberSaveable { mutableStateOf<String?>(null) }

    val states = items.loadState
    val loaded = states.refresh is LoadState.NotLoading
    if (loaded && items.itemCount == 0 && states.append.endOfPaginationReached) {
        LibraryEmptyState()
        return
    }
    // Errors are shown, never a blank or silently short list (research.md R11, Constitution XI).
    if (states.refresh is LoadState.Error && items.itemCount == 0) {
        FeedErrorScreen(onRetry = items::retry)
        return
    }
    val partlyFailed = listOf(states.refresh, states.append, states.prepend).any { it is LoadState.Error }
    Column(Modifier.fillMaxSize()) {
        if (partlyFailed) FeedErrorBanner(onRetry = items::retry)
        FeedGrid(session, state, items, now) { unavailableId = it }
    }
    UnavailableDialog(unavailableId, items) { unavailableId = null }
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
    items: LazyPagingItems<FeedItem>,
): Long {
    fun firstVisible() =
        state.grid.firstVisibleItemIndex
            .takeIf { it < items.itemCount }
            ?.let { items.peek(it)?.cursor }
    var now by remember { mutableLongStateOf(session.core.nowMillis()) }
    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(state, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (state.wasShown) state.refresh(firstVisible())
            state.wasShown = true
            launch {
                while (true) {
                    now = session.core.nowMillis()
                    delay(LABEL_TICK_MS)
                }
            }
            state.feed.changes.collect { state.refresh(firstVisible()) }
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
    state: LibraryState,
    items: LazyPagingItems<FeedItem>,
    now: Long,
    onUnavailable: (String) -> Unit,
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(MIN_CARD_WIDTH),
        state = state.grid,
        contentPadding = PaddingValues(Tokens.Spacing.m),
        horizontalArrangement = Arrangement.spacedBy(Tokens.Spacing.m),
        verticalArrangement = Arrangement.spacedBy(Tokens.Spacing.m),
        modifier = Modifier.fillMaxSize().testTag("library_feed"),
    ) {
        items(
            count = items.itemCount,
            key = items.itemKey { it.id },
            contentType = items.itemContentType { "card" },
        ) { index ->
            items[index]?.let { item ->
                LibraryCard(
                    item = item,
                    pictures = session.pictures.imageLoader,
                    colors = session.core.cardColors,
                    now = now,
                    onUnavailable = { onUnavailable(it.id) },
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

private const val LABEL_TICK_MS = 60_000L

/** Trace section measured by LibraryScrollBenchmark (SC-001). */
const val FIRST_PAGE_TRACE = "LibraryFirstPage"

/** Cards are at least this wide; a phone gets one column, wider windows more (research.md R4). */
private val MIN_CARD_WIDTH = 320.dp
