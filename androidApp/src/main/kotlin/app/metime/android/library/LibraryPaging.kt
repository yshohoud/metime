package app.metime.android.library

import android.database.SQLException
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
import app.metime.core.feed.LibraryFilter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import java.io.IOException

/**
 * The Library for one core session (research.md R3, R10). Lives in
 * [app.metime.android.shell.AppSession], outside the screen, so switching areas and back keeps the
 * place (FR-012) and the filters (FR-020), which a new session starts without.
 */
class LibraryState(
    val feed: LibraryFeed,
    private val scope: CoroutineScope,
    private val readFailure: FeedReadFailure? = null,
) {
    /** What's listed now: its filter, pages and scroll position. */
    var list by mutableStateOf(LibraryList(feed, scope, readFailure, LibraryFilter.NONE))
        private set

    /** A filter was chosen this session: the bar then stays while lists load, and its open menu with it. */
    var filtersUsed = false
        private set

    /** The SC-001 trace: begun once per session, ended when the first cards are shown. */
    var firstPageTraceStarted = false
    var firstPageShown = false

    /** Lists what [filter] keeps, from the top: a new list, so the old one's place doesn't carry over. */
    fun show(filter: LibraryFilter) {
        if (filter == list.filter) return
        filtersUsed = true
        val old = list
        list = LibraryList(feed, scope, readFailure, filter)
        old.close()
    }
}

/** The pages and scroll position of the Library under one [filter]. */
class LibraryList(
    private val feed: LibraryFeed,
    scope: CoroutineScope,
    private val readFailure: FeedReadFailure?,
    val filter: LibraryFilter,
) {
    /** Paging keeps a collector running for as long as its scope lives, so each list has its own. */
    private val pagesScope = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]))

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
        ) { FeedPagingSource(feed, readFailure, filter) { anchor }.also { source = it } }
            .flow
            .cachedIn(pagesScope)

    val grid = LazyGridState()

    /** True once this list has been on screen; coming back reloads it. */
    var wasShown = false

    /**
     * Reloads everything down to [firstVisible] (the item at the top of the screen), so the grid,
     * which keeps its place by item key, finds it and nothing moves (FR-004, FR-012).
     */
    fun refresh(firstVisible: FeedCursor?) {
        anchor = firstVisible
        source?.invalidate()
    }

    /** Stops paging: another list has replaced this one. */
    fun close() = pagesScope.cancel()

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
    private val filter: LibraryFilter,
    private val anchor: () -> FeedCursor?,
) : PagingSource<FeedKey, FeedItem>() {
    override suspend fun load(params: LoadParams<FeedKey>): LoadResult<FeedKey, FeedItem> =
        try {
            readFailure?.check(firstPage = params.key == null)
            val page: FeedPage =
                when (val key = params.key) {
                    null -> feed.firstPage(params.loadSize, filter)
                    is FeedKey.After -> feed.pageAfter(key.cursor, params.loadSize, filter)
                    is FeedKey.Before -> feed.pageBefore(key.cursor, params.loadSize, filter)
                    is FeedKey.Through -> feed.pagesThrough(key.cursor, params.loadSize, filter)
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
