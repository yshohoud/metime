package app.metime.core.feed

import app.metime.core.library.LibraryConnection
import app.metime.core.library.model.Availability
import app.metime.core.library.model.ContentItem
import app.metime.core.library.model.EnrichmentStatus
import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.ItemState
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** A feed row: the columns the feed reads, as a [ContentItem] (url and local_ref left out, FR-019). */
internal class FeedRow(
    val item: ContentItem,
    val hasNotes: Boolean,
) {
    /** Listed among the items of unknown length. */
    var inUnknownLengths = false
}

/**
 * The library rows [LibraryFeed]'s pages are made of, in the feed's order. Filtered by length, that
 * is every row in the chosen lengths, then every row whose length isn't known (FR-020).
 */
internal class FeedRows(
    private val connection: LibraryConnection,
    private val filters: FeedFilterReader,
) {
    private val queries get() = connection.database.contentItemQueries

    /** Up to [limit] rows down the list from [from] (the top when null), into the unknown lengths if needed. */
    suspend fun after(
        from: FeedCursor?,
        limit: Int,
        filter: LibraryFilter,
    ): List<FeedRow> {
        if (filter.lengths.isEmpty()) return scan(from, limit, filter, read = ::rowsAfter)
        val inUnknown = from?.unknownLength == true
        val known = if (inUnknown) emptyList() else scan(from, limit, filter, read = ::rowsAfter)
        if (known.size == limit) return known
        return known + scan(from.takeIf { inUnknown }, limit - known.size, filter, unknownLength = true, ::rowsAfter)
    }

    /** Up to [limit] rows up the list from [from], closest first, out of the unknown lengths if needed. */
    suspend fun before(
        from: FeedCursor,
        limit: Int,
        filter: LibraryFilter,
    ): List<FeedRow> {
        if (filter.lengths.isEmpty() || !from.unknownLength) return scan(from, limit, filter, read = ::rowsBefore)
        val unknown = scan(from, limit, filter, unknownLength = true, ::rowsBefore)
        if (unknown.size == limit) return unknown
        return unknown + scan(BOTTOM, limit - unknown.size, filter, read = ::rowsBefore)
    }

    /** Every row from the top down to and including [position], which may be among the unknown lengths. */
    fun through(
        position: FeedCursor,
        filter: LibraryFilter,
    ): List<FeedRow> =
        if (filter.lengths.isNotEmpty() && position.unknownLength) {
            rowsThrough(BOTTOM).keeping(filter) + rowsThrough(position).keeping(filter, unknownLength = true)
        } else {
            rowsThrough(position).keeping(filter)
        }

    private fun rowsBefore(
        from: FeedCursor?,
        count: Long,
    ): List<FeedRow> {
        val start = from ?: BOTTOM
        return queries.feedPageBefore(start.savedAt, start.id, count, ::row).executeAsList()
    }

    private fun rowsThrough(position: FeedCursor): List<FeedRow> =
        queries.feedThrough(position.savedAt, position.id, ::row).executeAsList()

    private fun rowsAfter(
        from: FeedCursor?,
        count: Long,
    ): List<FeedRow> =
        if (from == null) {
            queries.feedFirstPage(count, ::row).executeAsList()
        } else {
            queries.feedPageAfter(from.savedAt, from.id, count, ::row).executeAsList()
        }

    /**
     * Up to [limit] rows [filter] keeps, going on from [from] with [read]. A filter may keep few
     * rows, so this reads on, [FILTER_SCAN_SIZE] at a time, until there are enough or none are
     * left; a filter changed meanwhile cancels it between reads.
     */
    private suspend fun scan(
        from: FeedCursor?,
        limit: Int,
        filter: LibraryFilter,
        unknownLength: Boolean = false,
        read: (FeedCursor?, Long) -> List<FeedRow>,
    ): List<FeedRow> {
        if (!filter.isActive) return read(from, limit.toLong())
        val found = mutableListOf<FeedRow>()
        var position = from
        do {
            currentCoroutineContext().ensureActive()
            val rows = read(position, FILTER_SCAN_SIZE)
            found += rows.keeping(filter, unknownLength)
            position = rows.lastOrNull()?.item?.let { FeedCursor(it.savedAt, it.id) }
        } while (found.size < limit && rows.size.toLong() == FILTER_SCAN_SIZE)
        return found.take(limit)
    }

    private fun List<FeedRow>.keeping(
        filter: LibraryFilter,
        unknownLength: Boolean = false,
    ): List<FeedRow> {
        if (!filter.isActive) return this
        return chunked(FILTER_SCAN_SIZE.toInt()).flatMap { rows ->
            val kept = filters.matching(rows.map { it.item }, filter, unknownLength)
            rows.filter { it.item.id in kept }.onEach { it.inUnknownLengths = unknownLength }
        }
    }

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
    ): FeedRow =
        FeedRow(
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

    private companion object {
        /** Below every item. */
        val BOTTOM = FeedCursor(Long.MIN_VALUE, "")

        /** Rows read at a time while filtering; also under SQLite's limit of values in one query. */
        const val FILTER_SCAN_SIZE = 500L
    }
}
