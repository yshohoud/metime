package app.metime.core.feed

import app.cash.sqldelight.coroutines.asFlow
import app.metime.core.library.LibraryConnection
import app.metime.core.library.model.ItemKind
import app.metime.core.lookup.Metadata
import app.metime.core.music.AlbumSummary
import app.metime.core.music.ArtistKind
import app.metime.core.music.AudioGenres
import app.metime.core.music.ReleaseDate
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
 * Filtered by length, the list has two such sections: the chosen lengths, then unknown ones (FR-020).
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
    private val rows = FeedRows(connection, FeedFilterReader(connection, mapper))

    /** The first page, newest first. Here and below, only items [LibraryFilter] keeps (FR-020). */
    @Throws(Exception::class)
    suspend fun firstPage(
        limit: Int = PAGE_SIZE,
        filter: LibraryFilter = LibraryFilter.NONE,
    ): FeedPage =
        read(limit) {
            val items = rows.after(null, limit, filter).toFeed()
            FeedPage(items, next = items.nextIfFull(limit), previous = null)
        }

    /** The page after [cursor]: items saved earlier, or at the same time with a smaller id. */
    @Throws(Exception::class)
    suspend fun pageAfter(
        cursor: FeedCursor,
        limit: Int = PAGE_SIZE,
        filter: LibraryFilter = LibraryFilter.NONE,
    ): FeedPage =
        read(limit) {
            val items = rows.after(cursor, limit, filter).toFeed()
            FeedPage(items, next = items.nextIfFull(limit), previous = items.firstOrNull()?.cursor)
        }

    /** The up to [limit] newer items closest to [cursor], newest first. */
    @Throws(Exception::class)
    suspend fun pageBefore(
        cursor: FeedCursor,
        limit: Int = PAGE_SIZE,
        filter: LibraryFilter = LibraryFilter.NONE,
    ): FeedPage =
        read(limit) {
            val items = rows.before(cursor, limit, filter).asReversed().toFeed()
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
        filter: LibraryFilter = LibraryFilter.NONE,
    ): FeedPage =
        read(limit) {
            val through = rows.through(anchor, filter)
            val after = rows.after(anchor, limit, filter)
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
        block: suspend () -> T,
    ): T {
        require(limit > 0) { "limit must be at least 1" }
        return withContext(dispatcher) { block() }
    }

    private fun List<FeedRow>.toFeed(): List<FeedItem> {
        val now = clock.now().toEpochMilliseconds()
        val shows = showSummaries(filter { it.item.kind == ItemKind.Show }.map { it.item.id })
        val albums =
            albumSummaries(filter { it.item.kind == ItemKind.Album }.associate { it.item.id to it.item.metadata })
        return map { mapper.map(it.item, it.hasNotes, now, shows[it.item.id], it.inUnknownLengths, albums[it.item.id]) }
    }

    /** The albums on a page (feature 007, FR-020): one query, none without albums. */
    private fun albumSummaries(metadata: Map<String, String>): Map<String, AlbumSummary> {
        if (metadata.isEmpty()) return emptyMap()
        return connection.database.musicAlbumQueries
            .summaries(metadata.keys)
            .executeAsList()
            .associate {
                val kind = ArtistKind.from(it.artist_kind)
                it.item_id to
                    AlbumSummary(
                        trackCount = it.track_count.toInt(),
                        artist = it.artist.takeIf { kind == ArtistKind.Tag },
                        artistKind = kind,
                        year = ReleaseDate.parse(it.release_date)?.year,
                        titleMissing = it.title_missing == 1L,
                        skipped = (it.skipped_unplayable + it.skipped_unreadable).toInt(),
                        isMusic =
                            AudioGenres.isMusic(
                                it.genre,
                                Metadata.isCoverFoundOnline(metadata.getValue(it.item_id)),
                            ),
                        hasArtistPhoto = Metadata.isArtistPhoto(metadata.getValue(it.item_id)),
                    )
            }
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

    companion object {
        const val PAGE_SIZE = 60
    }
}
