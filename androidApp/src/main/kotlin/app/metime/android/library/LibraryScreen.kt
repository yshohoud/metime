package app.metime.android.library

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemContentType
import androidx.paging.compose.itemKey
import app.metime.android.R
import app.metime.android.shell.AppSession
import app.metime.android.theme.Tokens
import app.metime.core.feed.FeedAvailability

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

    // Reload when items or notes change, only while the Library is on screen (contract), and on
    // coming back, since changes made meanwhile weren't watched.
    // Reloads keep the item at the top of the screen at the top (FR-004, FR-012).
    fun firstVisible() =
        state.grid.firstVisibleItemIndex
            .takeIf { it < items.itemCount }
            ?.let { items.peek(it)?.cursor }
    LaunchedEffect(state) {
        if (state.wasShown) state.refresh(firstVisible())
        state.wasShown = true
        state.feed.changes.collect { state.refresh(firstVisible()) }
    }
    var unavailableId by rememberSaveable { mutableStateOf<String?>(null) }

    val loaded = items.loadState.refresh is LoadState.NotLoading
    if (loaded && items.itemCount == 0 && items.loadState.append.endOfPaginationReached) {
        LibraryEmptyState()
        return
    }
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
                    onUnavailable = { unavailableId = it.id },
                )
            }
        }
    }

    val shownUnavailable =
        unavailableId?.let { id -> items.itemSnapshotList.items.firstOrNull { it.id == id } }
    val reason = (shownUnavailable?.availability as? FeedAvailability.Unavailable)?.reason
    if (reason != null) {
        val res = LocalResources.current
        AlertDialog(
            onDismissRequest = { unavailableId = null },
            confirmButton = { TextButton(onClick = { unavailableId = null }) { Text(stringResource(R.string.ok)) } },
            title = { Text(stringResource(R.string.unavailable_title)) },
            text = { Text(CardText.unavailableReason(res, reason)) },
            modifier = Modifier.testTag("dialog_unavailable"),
        )
    }
}

/** Cards are at least this wide; a phone gets one column, wider windows more (research.md R4). */
private val MIN_CARD_WIDTH = 320.dp
