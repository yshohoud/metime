package app.metime.core.feed

import app.metime.core.library.model.ContentItem
import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.ItemState
import app.metime.core.shows.ShowType

/** How far along an item is, as a Library filter (feature 002, FR-020). */
enum class LibraryStatusFilter { NOT_STARTED, IN_PROGRESS, FINISHED }

/** What an item is, as a Library filter (feature 002, FR-020). */
enum class LibraryTypeFilter { VIDEO, AUDIO, ARTICLE }

/** How long an item is, as a Library filter: each length is in exactly one of them (feature 002, FR-020). */
enum class LibraryLengthFilter { UNDER_10_MIN, FROM_10_TO_30_MIN, FROM_30_TO_60_MIN, FROM_60_MIN }

/**
 * Which items the Library shows (feature 002, FR-020). Choices within a group widen it (video or
 * audio); groups narrow each other (audio, and under 10 minutes). An empty group allows everything. With
 * [lengths], items whose length isn't known are listed too, after all the others.
 */
data class LibraryFilter(
    val statuses: Set<LibraryStatusFilter> = emptySet(),
    val types: Set<LibraryTypeFilter> = emptySet(),
    val lengths: Set<LibraryLengthFilter> = emptySet(),
) {
    val isActive: Boolean get() = statuses.isNotEmpty() || types.isNotEmpty() || lengths.isNotEmpty()

    /** This filter with [status] chosen, or no longer chosen if it was. */
    fun toggling(status: LibraryStatusFilter): LibraryFilter = copy(statuses = statuses.toggled(status))

    /** This filter with [type] chosen, or no longer chosen if it was. */
    fun toggling(type: LibraryTypeFilter): LibraryFilter = copy(types = types.toggled(type))

    /** This filter with [length] chosen, or no longer chosen if it was. */
    fun toggling(length: LibraryLengthFilter): LibraryFilter = copy(lengths = lengths.toggled(length))

    private fun <T> Set<T>.toggled(value: T): Set<T> = if (value in this) this - value else this + value

    companion object {
        /** Everything. */
        val NONE = LibraryFilter()
    }
}

/** How far through its episodes or posts a show is. */
internal class ShowPlayback(
    val episodes: Long,
    val started: Long,
    val finished: Long,
)

/** An item's status; a show's comes from its episodes ([show]), since the show itself is never played. */
internal fun statusOf(
    item: ContentItem,
    show: ShowPlayback?,
): LibraryStatusFilter =
    when {
        item.kind == ItemKind.Show ->
            when {
                show == null || show.started == 0L -> LibraryStatusFilter.NOT_STARTED
                show.finished == show.episodes -> LibraryStatusFilter.FINISHED
                else -> LibraryStatusFilter.IN_PROGRESS
            }
        item.state == ItemState.Finished -> LibraryStatusFilter.FINISHED
        item.state == ItemState.InProgress -> LibraryStatusFilter.IN_PROGRESS
        // A state from a newer version shows no progress on its card, so it's found where that puts it.
        else -> LibraryStatusFilter.NOT_STARTED
    }

/** The types an item is found under: none when it isn't known what it is. */
internal fun typesOf(
    kind: ItemKind,
    show: ShowType?,
): Set<LibraryTypeFilter> =
    when (kind) {
        ItemKind.Video, ItemKind.Playlist -> setOf(LibraryTypeFilter.VIDEO)
        ItemKind.PodcastEpisode -> setOf(LibraryTypeFilter.AUDIO)
        // A saved page is something to read, whether or not its lookup could tell it was an article.
        ItemKind.Article, ItemKind.Link -> setOf(LibraryTypeFilter.ARTICLE)
        // A file from the user's folders isn't known to be one or the other.
        ItemKind.LocalMedia -> setOf(LibraryTypeFilter.VIDEO, LibraryTypeFilter.AUDIO)
        // Feature 007: a music album from the user's folders.
        ItemKind.Album -> setOf(LibraryTypeFilter.AUDIO)
        ItemKind.Show ->
            when (show) {
                ShowType.PODCAST -> setOf(LibraryTypeFilter.AUDIO)
                ShowType.BLOG -> setOf(LibraryTypeFilter.ARTICLE)
                ShowType.PENDING, null -> emptySet()
            }
        is ItemKind.Unknown -> emptySet()
    }

/** The length an item is found under, by what its card shows; null when its length isn't known. */
internal fun lengthOf(length: ItemLength?): LibraryLengthFilter? {
    val minutes =
        when (length) {
            is ItemLength.Duration -> length.seconds / SECONDS_PER_MINUTE
            is ItemLength.ReadingTime -> length.minutes.toLong()
            ItemLength.Unknown, null -> return null
        }
    return when {
        minutes < TEN -> LibraryLengthFilter.UNDER_10_MIN
        minutes < THIRTY -> LibraryLengthFilter.FROM_10_TO_30_MIN
        minutes < SIXTY -> LibraryLengthFilter.FROM_30_TO_60_MIN
        else -> LibraryLengthFilter.FROM_60_MIN
    }
}

private const val SECONDS_PER_MINUTE = 60L
private const val TEN = 10L
private const val THIRTY = 30L
private const val SIXTY = 60L
