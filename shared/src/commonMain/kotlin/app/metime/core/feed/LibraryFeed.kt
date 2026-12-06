package app.metime.core.feed

import app.cash.sqldelight.coroutines.asFlow
import app.metime.core.library.LibraryConnection
import app.metime.core.library.model.Availability
import app.metime.core.library.model.ContentItem
import app.metime.core.library.model.EnrichmentStatus
import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.ItemState
import app.metime.core.platform.Clock
import app.metime.core.shows.CheckOutcome
import app.metime.core.shows.ShowSummary
import app.metime.core.shows.ShowType
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * The Library feed (contracts/library-feed-api.md, research.md R1–R2): keyset pages on
 * (savedAt DESC, id DESC), so every item appears once and paging costs the same deep in the list.
 * Every read runs on the core's library thread (review invariant 17). Storage errors are thrown,
 * never turned into empty pages (research.md R11).
 */
class LibraryFeed internal constructor(
    private val connection: LibraryConnection,
    private val dispatcher: CoroutineDispatcher,
    private val clock: Clock,
    private val mapper: FeedItemMapper,
) {
    private val queries get() = connection.database.contentItemQueries

    /** The first page, newest first. */
    @Throws(Exception::class)
    suspend fun firstPage(limit: Int = PAGE_SIZE): FeedPage =
        read(limit) {
            val items = queries.feedFirstPage(limit.toLong(), ::row).executeAsList().toFeed()
            FeedPage(items, next = items.nextIfFull(limit), previous = null)
        }

    /** The page after [cursor]: items saved earlier, or at the same time with a smaller id. */
    @Throws(Exception::class)
    suspend fun pageAfter(
        cursor: FeedCursor,
        limit: Int = PAGE_SIZE,
    ): FeedPage =
        read(limit) {
            val items = queries.feedPageAfter(cursor.savedAt, cursor.id, limit.toLong(), ::row).executeAsList().toFeed()
            FeedPage(items, next = items.nextIfFull(limit), previous = items.firstOrNull()?.cursor)
        }

    /** The up to [limit] newer items closest to [cursor], newest first. */
    @Throws(Exception::class)
    suspend fun pageBefore(
        cursor: FeedCursor,
        limit: Int = PAGE_SIZE,
    ): FeedPage =
        read(limit) {
            val items =
                queries
                    .feedPageBefore(cursor.savedAt, cursor.id, limit.toLong(), ::row)
                    .executeAsList()
                    .asReversed()
                    .toFeed()
            FeedPage(
                items,
                next = items.lastOrNull()?.cursor,
                previous = if (items.size == limit) items.first().cursor else null,
            )
        }

    /**
     * Every item from the top down to and including [anchor]'s position, then up to [limit] more,
     * for reloading after a change without jumping. Works by position, so it also works when the
     * anchor item itself was removed.
     */
    @Throws(Exception::class)
    suspend fun pagesThrough(
        anchor: FeedCursor,
        limit: Int = PAGE_SIZE,
    ): FeedPage =
        read(limit) {
            val through = queries.feedThrough(anchor.savedAt, anchor.id, ::row).executeAsList()
            val after = queries.feedPageAfter(anchor.savedAt, anchor.id, limit.toLong(), ::row).executeAsList()
            val items = (through + after).toFeed()
            FeedPage(items, next = if (after.size == limit) items.last().cursor else null, previous = null)
        }

    /** Emits whenever items or notes change. Collect only while the Library is on screen. */
    val changes: Flow<Unit>
        get() =
            queries
                .feedChangeProbe()
                .asFlow()
                .drop(1)
                .map { }

    private suspend fun <T> read(
        limit: Int,
        block: () -> T,
    ): T {
        require(limit > 0) { "limit must be at least 1" }
        return withContext(dispatcher) { block() }
    }

    private fun List<Row>.toFeed(): List<FeedItem> {
        val now = clock.now().toEpochMilliseconds()
        val shows = showSummaries(filter { it.item.kind == ItemKind.Show }.map { it.item.id })
        return map { mapper.map(it.item, it.hasNotes, now, shows[it.item.id]) }
    }

    /** The shows on a page, by primary key (feature 005, research R12): one query, none without shows. */
    private fun showSummaries(ids: List<String>): Map<String, ShowSummary> {
        if (ids.isEmpty()) return emptyMap()
        return connection.database.feedShowQueries
            .summaries(ids)
            .executeAsList()
            .associate {
                it.item_id to
                    ShowSummary(
                        type = ShowType.from(it.show_type),
                        episodeCount = it.episode_count.toInt(),
                        newCount = it.new_count.toInt(),
                        needsSignIn = it.needs_sign_in == 1L,
                        lastCheckFailed = CheckOutcome.from(it.last_outcome)?.isFailure == true,
                        hasCredentials = it.has_credentials == 1L,
                    )
            }
    }

    private fun List<FeedItem>.nextIfFull(limit: Int): FeedCursor? = if (size == limit) last().cursor else null

    /** A feed row: the columns the feed reads, as a [ContentItem] (url and local_ref left out, FR-019). */
    private class Row(
        val item: ContentItem,
        val hasNotes: Boolean,
    )

    @Suppress("LongParameterList") // One parameter per selected column (SQLDelight mapper).
    private fun row(
        id: String,
        kind: String,
        source: String,
        title: String,
        thumbnailUrl: String?,
        durationSeconds: Long?,
        state: String,
        progressSeconds: Long,
        availability: String,
        metadata: String,
        savedAt: Long,
        hasNotes: Boolean,
    ): Row =
        Row(
            ContentItem(
                id = id,
                kind = ItemKind.from(kind),
                source = source,
                url = null,
                localRef = null,
                identityKey = null,
                title = title,
                thumbnailUrl = thumbnailUrl,
                durationSeconds = durationSeconds,
                state = ItemState.from(state),
                progressSeconds = progressSeconds,
                availability = Availability.from(availability),
                enrichmentStatus = EnrichmentStatus.Done,
                metadata = metadata,
                savedAt = savedAt,
                createdAt = savedAt,
                updatedAt = savedAt,
            ),
            hasNotes,
        )

    companion object {
        const val PAGE_SIZE = 60
    }
}
