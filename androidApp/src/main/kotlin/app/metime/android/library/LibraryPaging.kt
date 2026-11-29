package app.metime.android.library

import android.database.SQLException
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.PagingSource
import androidx.paging.PagingState
import androidx.paging.cachedIn
import app.metime.core.feed.FeedCursor
import app.metime.core.feed.FeedItem
import app.metime.core.feed.FeedPage
import app.metime.core.feed.LibraryFeed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import java.io.IOException

/**
 * The Library's pages and scroll position for one core session (research.md R3, R10). Lives in
 * [app.metime.android.shell.AppSession], outside the screen, so switching areas and back keeps the
 * place (FR-012).
 */
class LibraryState(
    val feed: LibraryFeed,
    scope: CoroutineScope,
) {
    @Volatile private var source: FeedPagingSource? = null

    val pages: Flow<PagingData<FeedItem>> =
        Pager(
            PagingConfig(
                pageSize = LibraryFeed.PAGE_SIZE,
                prefetchDistance = PREFETCH,
                initialLoadSize = LibraryFeed.PAGE_SIZE,
                enablePlaceholders = false,
            ),
        ) { FeedPagingSource(feed).also { source = it } }
            .flow
            .cachedIn(scope)

    val grid = LazyGridState()

    /** True once the Library has been on screen this session; coming back reloads it. */
    var wasShown = false

    /** Reloads around the first visible item, keeping the place (FR-004). */
    fun refresh() {
        source?.invalidate()
    }

    private companion object {
        const val PREFETCH = 20
    }
}

/** Where a page starts: the top, or after / before a position in the feed. */
sealed interface FeedKey {
    data class After(
        val cursor: FeedCursor,
    ) : FeedKey

    data class Before(
        val cursor: FeedCursor,
    ) : FeedKey
}

/** Paging 3 over [LibraryFeed]'s keyset pages. */
class FeedPagingSource(
    private val feed: LibraryFeed,
) : PagingSource<FeedKey, FeedItem>() {
    override suspend fun load(params: LoadParams<FeedKey>): LoadResult<FeedKey, FeedItem> =
        try {
            val page: FeedPage =
                when (val key = params.key) {
                    null -> feed.firstPage(params.loadSize)
                    is FeedKey.After -> feed.pageAfter(key.cursor, params.loadSize)
                    is FeedKey.Before -> feed.pageBefore(key.cursor, params.loadSize)
                }
            LoadResult.Page(
                data = page.items,
                prevKey = page.previous?.let { FeedKey.Before(it) },
                nextKey = page.next?.let { FeedKey.After(it) },
            )
        } catch (e: SQLException) {
            LoadResult.Error(e)
        } catch (e: IOException) {
            LoadResult.Error(e)
        } catch (e: IllegalStateException) {
            // The library closed under the read (erase or restart); a new session replaces this one.
            LoadResult.Error(e)
        }

    /**
     * After a change, reload from the item just above the first one in view: the reloaded page
     * starts at that item, and the grid keeps its place by item key.
     */
    override fun getRefreshKey(state: PagingState<FeedKey, FeedItem>): FeedKey? {
        val anchor = state.anchorPosition ?: return null
        if (anchor == 0) return null
        val above = state.closestItemToPosition(anchor - 1) ?: return null
        return FeedKey.After(above.cursor)
    }
}
