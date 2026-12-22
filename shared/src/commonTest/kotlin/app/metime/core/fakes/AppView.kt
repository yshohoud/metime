package app.metime.core.fakes

import app.metime.core.AppCore
import app.metime.core.export.DeletedItemDto
import app.metime.core.export.EventDto
import app.metime.core.export.ExportProgress
import app.metime.core.export.ItemDto
import app.metime.core.export.PlaylistDto
import app.metime.core.feed.FeedItem
import app.metime.core.feed.LibraryFilter
import kotlinx.coroutines.flow.last
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okio.Path.Companion.toPath
import kotlin.test.assertIs
import kotlin.time.Instant

/**
 * How tests see the library the way the app does (the user's rule: tests act and check through the
 * app's own code, never through database rows). The Library is read through [AppCore.libraryFeed];
 * everything the Library doesn't show (state, progress, history, notes, deleted items' history,
 * settings) is read from the app's own export, the complete user-visible copy of the library.
 */
internal suspend fun AppCore.feedItems(filter: LibraryFilter = LibraryFilter.NONE): List<FeedItem> {
    val items = mutableListOf<FeedItem>()
    var page = libraryFeed.firstPage(filter = filter)
    items += page.items
    while (true) {
        val next = page.next ?: break
        page = libraryFeed.pageAfter(next, filter = filter)
        items += page.items
    }
    return items
}

/** The Library's card for [id], or null when the Library doesn't show it (deleted, or never saved). */
internal suspend fun AppCore.feedItemOrNull(id: String): FeedItem? = feedItems().firstOrNull { it.id == id }

/** The Library's card for [id]; fails when the Library doesn't show it. */
internal suspend fun AppCore.feedItem(id: String): FeedItem =
    checkNotNull(feedItemOrNull(id)) { "The Library doesn't show item $id" }

/** The library as the app exports it (contracts/library-export.schema.json). */
@Serializable
internal data class ExportedLibrary(
    val salvage: Boolean = false,
    val items: List<ItemDto>,
    val playlists: List<PlaylistDto>,
    val engagementEvents: List<EventDto>,
    val deletedItemHistory: List<DeletedItemDto>,
    val settings: JsonObject,
) {
    fun itemOrNull(id: String): ItemDto? = items.firstOrNull { it.id == id }

    fun item(id: String): ItemDto = checkNotNull(itemOrNull(id)) { "The export has no item $id" }

    /**
     * The item's history, oldest first, as exported (a live item's, or a deleted one's). Events at the
     * same moment have no order the app shows, so two of one item at the same moment fail here: tests
     * move the clock between actions that record history.
     */
    fun events(itemId: String): List<EventDto> {
        val events = eventsInAnyOrder(itemId)
        val moments = events.map { Instant.parse(it.occurredAt) }
        check(moments.toSet().size == moments.size) {
            "Events of item $itemId at the same moment have no order: move the test clock between them"
        }
        return events
    }

    /**
     * The item's history by time, for checks that don't depend on order (counts, filters, contains):
     * one action can record two events at the same moment (an ended episode is finished and its time
     * spent), and those have no order.
     */
    fun eventsInAnyOrder(itemId: String): List<EventDto> =
        (engagementEvents + deletedItemHistory.flatMap { it.events })
            .filter { it.itemId == itemId }
            .sortedBy { Instant.parse(it.occurredAt) }

    fun eventTypes(itemId: String): List<String> = events(itemId).map { it.type }

    fun deleted(itemId: String): DeletedItemDto? = deletedItemHistory.firstOrNull { it.id == itemId }
}

private val exportReader = Json { ignoreUnknownKeys = true }

/** Exports the library with the app's own export and reads the file back. */
internal suspend fun AppCore.exported(): ExportedLibrary {
    val done = assertIs<ExportProgress.Completed>(export.export().last())
    val text = testFileSystem.read(done.path.toPath()) { readUtf8() }
    return exportReader.decodeFromString(ExportedLibrary.serializer(), text)
}
