package app.metime.core.feed

import app.metime.core.library.LibraryConnection
import app.metime.core.library.model.ContentItem
import app.metime.core.library.model.ItemKind
import app.metime.core.shows.ShowType

/**
 * Which library rows a [LibraryFilter] keeps (feature 002, FR-020). Lengths come from [mapper], so
 * an item is found under the length its card shows. Checks the cheap things first: an article's
 * length is read from its metadata.
 */
internal class FeedFilterReader(
    private val connection: LibraryConnection,
    private val mapper: FeedItemMapper,
) {
    /** With [unknownLength], the items whose length isn't known instead of those in the chosen lengths. */
    fun matching(
        items: List<ContentItem>,
        filter: LibraryFilter,
        unknownLength: Boolean,
    ): Set<String> {
        val shows = items.filter { it.kind == ItemKind.Show }.map { it.id }
        val types = if (filter.types.isEmpty()) emptyMap() else showTypes(shows)
        val playback = if (filter.statuses.isEmpty()) emptyMap() else showPlayback(shows)
        return items
            .filter { filter.statuses.isEmpty() || statusOf(it, playback[it.id]) in filter.statuses }
            .filter { item -> filter.types.isEmpty() || typesOf(item.kind, types[item.id]).any { it in filter.types } }
            .filter { item ->
                if (filter.lengths.isEmpty()) return@filter true
                val length = lengthOf(mapper.length(item))
                if (unknownLength) length == null else length in filter.lengths
            }.mapTo(mutableSetOf()) { it.id }
    }

    private fun showTypes(ids: List<String>): Map<String, ShowType> {
        if (ids.isEmpty()) return emptyMap()
        return connection.database.feedShowQueries
            .summaries(ids)
            .executeAsList()
            .associate { it.item_id to ShowType.from(it.show_type) }
    }

    private fun showPlayback(ids: List<String>): Map<String, ShowPlayback> {
        if (ids.isEmpty()) return emptyMap()
        return connection.database.feedEpisodeQueries
            .playbackAmong(ids)
            .executeAsList()
            .associate { it.show_id to ShowPlayback(it.episodes, it.started, it.finished) }
    }
}
