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
    private val readFailure: FeedReadFailure? = null,
) {
    @Volatile private var source: FeedPagingSource? = null

    /** The item at the top of the screen when [refresh] was called; reloads keep it there. */
    @Volatile private var anchor: FeedCursor? = null

    val pages: Flow<PagingData<FeedItem>> =
        Pager(
            PagingConfig(
                pageSize = LibraryFeed.PAGE_SIZE,
                prefetchDistance = PREFETCH,
                initialLoadSize = LibraryFeed.PAGE_SIZE,
                enablePlaceholders = false,
            ),
        ) { FeedPagingSource(feed, readFailure) { anchor }.also { source = it } }
            .flow
            .cachedIn(scope)

    val grid = LazyGridState()

    /** True once the Library has been on screen this session; coming back reloads it. */
    var wasShown = false

    /** True once the first cards were shown this session (the SC-001 trace ends there). */
    var firstPageShown = false

    /**
     * Reloads everything down to [firstVisible] (the item at the top of the screen), so the grid,
     * which keeps its place by item key, finds it and nothing moves (FR-004, FR-012).
     */
    fun refresh(firstVisible: FeedCursor?) {
        anchor = firstVisible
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

    /** A reload: every item from the top down to this position, then a page more. */
    data class Through(
        val cursor: FeedCursor,
    ) : FeedKey
}

/** Paging 3 over [LibraryFeed]'s keyset pages. */
class FeedPagingSource(
    private val feed: LibraryFeed,
    private val readFailure: FeedReadFailure?,
    private val anchor: () -> FeedCursor?,
) : PagingSource<FeedKey, FeedItem>() {
    override suspend fun load(params: LoadParams<FeedKey>): LoadResult<FeedKey, FeedItem> =
        try {
            if (readFailure?.failNow(firstPage = params.key == null) ==
                true
            ) {
                throw IOException("Simulated read failure")
            }
            val page: FeedPage =
                when (val key = params.key) {
                    null -> feed.firstPage(params.loadSize)
                    is FeedKey.After -> feed.pageAfter(key.cursor, params.loadSize)
                    is FeedKey.Before -> feed.pageBefore(key.cursor, params.loadSize)
                    is FeedKey.Through -> feed.pagesThrough(key.cursor, params.loadSize)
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
     * A reload starts from the top and runs through the item that was at the top of the screen
     * (not Paging's anchor, which is the last item accessed, often below the screen).
     */
    override fun getRefreshKey(state: PagingState<FeedKey, FeedItem>): FeedKey? = anchor()?.let { FeedKey.Through(it) }
}
