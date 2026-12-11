package app.metime.android.playlists

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import app.metime.core.playlists.PlaylistEntryInfo
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * An entry held by its handle (feedback 2026-12-11): while it's held, the order shown ([working])
 * changes as it passes other rows, which slide aside; the move is saved only when it's let go.
 * [entries] is the playlist as saved, kept current by the screen.
 */
internal class PlaylistDragState(
    private val list: LazyListState,
) {
    var entries: List<PlaylistEntryInfo> = emptyList()
    var dragging by mutableStateOf<String?>(null)
        private set
    var working by mutableStateOf<List<PlaylistEntryInfo>?>(null)
        private set
    private var anchor: Pair<Int, Int>? = null
    private var startTop by mutableIntStateOf(0)
    private var total by mutableFloatStateOf(0f)

    private fun drawn(id: String) = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == id }

    /** The held row stays under the finger wherever its place in the list has moved to. */
    fun translation(id: String): Float = startTop + total - (drawn(id)?.offset ?: startTop)

    /** Holds [entry] if nothing else is held; true when it's now held. */
    fun start(entry: PlaylistEntryInfo): Boolean {
        val row = drawn(entry.id)
        if (dragging != null || row == null) return false
        dragging = entry.id
        startTop = row.offset
        total = 0f
        // From the order on screen: a drop just made may not be saved yet.
        working = working ?: entries
        return true
    }

    /** Moves the held entry by [delta]. */
    fun drag(
        entry: PlaylistEntryInfo,
        delta: Float,
    ) {
        if (dragging != entry.id) return
        total += delta
        rehover()
    }

    /**
     * Moves the held entry into the place under it, as many rows as it has passed. The rows on screen
     * are placed in the order shown from their heights, since the list's positions can be a frame old.
     */
    private fun rehover() {
        val id = dragging ?: return
        val start = working ?: return
        val row = drawn(id) ?: return
        val ids = start.mapTo(HashSet()) { it.id }
        val infos = list.layoutInfo.visibleItemsInfo.filter { it.key in ids }
        val heights = infos.associate { it.key to it.size }
        val blockTop = infos.minOfOrNull { it.offset } ?: return
        val centre = startTop + total + row.size / 2f
        var order = start
        var moving = true
        while (moving) {
            var top = blockTop
            val rows =
                order.withIndex().filter { it.value.id in heights }.map { (index, entry) ->
                    val height = heights.getValue(entry.id)
                    PlaylistDropRow(index, top, height).also { top += height }
                }
            val from = order.indexOfFirst { it.id == id }
            val to = playlistHoverIndex(rows, from, centre)
            if (to == null) moving = false else order = order.toMutableList().apply { add(to, removeAt(from)) }
        }
        if (order === start) return
        // The list keeps its first row by key when rows move; when that row is one of those moving,
        // keep the scroll by position instead, so the rows on screen stay where they are drawn.
        val from = start.indexOfFirst { it.id == id }
        val to = order.indexOfFirst { it.id == id }
        val first = list.firstVisibleItemIndex - PLAYLIST_HEADER_ITEMS
        if (first in minOf(from, to)..maxOf(from, to)) {
            anchor = list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset
        }
        working = order
    }

    /**
     * Keeps the scroll by position after a move that included the top row. Called once the new order
     * is composed (a SideEffect): asked any earlier, a layout of the old order would use it up.
     */
    fun keepScroll() {
        val (index, offset) = anchor ?: return
        anchor = null
        list.requestScrollToItem(index, offset)
    }

    /**
     * How far the held row's centre is into the band at the top (negative) or bottom edge of the list,
     * once the finger has moved that way; 0 otherwise. A row grabbed where it's cut off by an edge
     * doesn't scroll the list until it's dragged toward that edge.
     */
    private fun past(): Float {
        val row = dragging?.let(::drawn) ?: return 0f
        val band = row.size / 2f
        val centre = startTop + total + band
        val layout = list.layoutInfo
        return when {
            total < -band / 2 && centre < layout.viewportStartOffset + band ->
                centre - layout.viewportStartOffset -
                    band
            total > band / 2 && centre > layout.viewportEndOffset - band -> centre - layout.viewportEndOffset + band
            else -> 0f
        }
    }

    /** While an entry is held: it follows each new layout, and the list scrolls at the edges. */
    suspend fun whileHeld() {
        if (dragging == null) return
        coroutineScope {
            launch { snapshotFlow { list.layoutInfo }.collect { rehover() } }
            autoScroll()
        }
    }

    /**
     * While an entry is held past the top or bottom edge, the list scrolls to show more places,
     * a frame at a time, until it's back inside or the list can't scroll further.
     */
    private suspend fun autoScroll() {
        snapshotFlow { past() != 0f }.collectLatest { outside ->
            while (outside) {
                withFrameNanos { }
                val past = past()
                val step = (dragging?.let(::drawn)?.size ?: 0) / PLAYLIST_SCROLL_STEPS_PER_ROW
                if (past == 0f || list.scrollBy(past.coerceIn(-step, step)) == 0f) break
                rehover()
            }
        }
    }

    /** Lets go of [entry]: the place to move it to, or null when it ends where it was. */
    fun end(entry: PlaylistEntryInfo): Int? {
        if (dragging != entry.id) return null
        val from = entries.indexOfFirst { it.id == entry.id }
        val to = working?.indexOfFirst { it.id == entry.id } ?: from
        dragging = null
        total = 0f
        val moves = from >= 0 && to >= 0 && to != from
        // The order shown stays until the saved order arrives (listChanged), so nothing jumps back.
        if (!moves) working = null
        return to.takeIf { moves }
    }

    /** A drag cut short: the playlist shows as saved. */
    fun stop(entry: PlaylistEntryInfo) {
        if (dragging != entry.id) return
        dragging = null
        total = 0f
        working = null
    }

    /** A move that couldn't be saved: the playlist shows as saved, unless another entry is now held. */
    fun revert() {
        if (dragging == null) working = null
    }

    /** The playlist changed (a saved move, a page loaded): show it as it is unless an entry is held. */
    fun listChanged(saved: List<PlaylistEntryInfo>) {
        entries = saved
        if (dragging == null) working = null
    }
}

/** The list's rows before the first entry (the playlist's header). */
private const val PLAYLIST_HEADER_ITEMS = 1

/** Edge auto-scroll moves at most this fraction of a row each frame. */
private const val PLAYLIST_SCROLL_STEPS_PER_ROW = 8f
