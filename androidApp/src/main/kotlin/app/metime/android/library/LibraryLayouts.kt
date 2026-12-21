package app.metime.android.library

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import app.metime.core.feed.LibraryFilter

/**
 * [bar] at the top and [content] below it, as a Column would, but with the bar composed last: it
 * comes after the cards for accessibility, so a card scrolled under it never takes part of the
 * chips' 48 dp touch targets (Compose reports a scrolled card's bounds above the grid's top edge on
 * Android 15+, edge to edge).
 */
@Composable
internal fun BarAbove(
    bar: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    Layout(contents = listOf(content, bar), modifier = Modifier.fillMaxSize()) { (contentParts, barParts), limits ->
        val loose = limits.copy(minHeight = 0)
        val bars = barParts.map { it.measure(loose) }
        val barHeight = bars.maxOfOrNull { it.height } ?: 0
        val below = loose.copy(maxHeight = (limits.maxHeight - barHeight).coerceAtLeast(0))
        val parts = contentParts.map { it.measure(below) }
        layout(limits.maxWidth, limits.maxHeight) {
            parts.forEach { it.place(0, barHeight) }
            bars.forEach { it.place(0, 0) }
        }
    }
}

/** The Library when its first page can't be read: the error, under the filters while any is on. */
@Composable
internal fun LibraryLoadFailed(
    filter: LibraryFilter,
    onFilter: (LibraryFilter) -> Unit,
    onRetry: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        // Kept while a filter is on, so it can still be turned off.
        if (filter.isActive) LibraryFilterBar(filter, onChange = onFilter)
        FeedErrorScreen(onRetry = onRetry)
    }
}
