package app.metime.core.feed

import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.ItemState
import app.metime.core.shows.AddResult
import app.metime.core.shows.ShowType
import app.metime.core.shows.ShowsTestSupport
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T022 (research R12): Library cards know a show's type and counts; the play button rule lives in the core. */
class FeedItemShowTest {
    private val t = ShowsTestSupport()

    @AfterTest
    fun tearDown() = t.close()

    @Test
    fun aShowsCardCarriesItsSummary() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val url = "https://slow.example.com/feed.xml"
            t.serve(url, "cases/rss-podcast.xml")
            val id = assertIs<AddResult.Added>(t.core.shows.add(url)).itemId
            t.core.items.add(NewItem(ItemKind.Article, "web", "https://example.com/a", "An article", null, null))
            val items =
                t.core.libraryFeed
                    .firstPage()
                    .items
            val show = items.single { it.id == id }
            assertEquals(ItemKind.Show, show.kind)
            assertEquals("Slow Mornings", show.title)
            val summary = show.show!!
            assertEquals(ShowType.PODCAST, summary.type)
            assertEquals(5, summary.episodeCount)
            assertEquals(1, summary.newCount)
            assertFalse(summary.needsSignIn)
            assertFalse(summary.lastCheckFailed)
            assertFalse(show.playable, "a show opens its screen, not a player")
            assertNull(items.single { it.id != id }.show)
        }

    @Test
    fun filtersFindAShowByItsFeedAndItsEpisodes() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val url = "https://slow.example.com/feed.xml"
            t.serve(url, "cases/rss-podcast.xml")
            val id = assertIs<AddResult.Added>(t.core.shows.add(url)).itemId
            val feed = t.core.libraryFeed

            suspend fun found(filter: LibraryFilter) = feed.firstPage(filter = filter).items.any { it.id == id }
            assertTrue(found(LibraryFilter(types = setOf(LibraryTypeFilter.AUDIO))))
            assertFalse(found(LibraryFilter(types = setOf(LibraryTypeFilter.ARTICLE, LibraryTypeFilter.VIDEO))))
            val byLength = feed.firstPage(filter = LibraryFilter(lengths = setOf(LibraryLengthFilter.FROM_60_MIN)))
            assertEquals(ItemLength.Unknown, byLength.items.single { it.id == id }.length, "a show has no length")
            assertTrue(found(LibraryFilter(statuses = setOf(LibraryStatusFilter.NOT_STARTED))))

            val episodes =
                t.core.shows
                    .episodes(id, limit = 10)
                    .episodes
                    .map { it.id }
            val queries = t.core.connection.database.feedEpisodeQueries
            queries.setPlayback(ItemState.Finished.raw, 0, 0, episodes.first())
            assertTrue(found(LibraryFilter(statuses = setOf(LibraryStatusFilter.IN_PROGRESS))))
            episodes.forEach { queries.setPlayback(ItemState.Finished.raw, 0, 0, it) }
            assertTrue(found(LibraryFilter(statuses = setOf(LibraryStatusFilter.FINISHED))))
            assertFalse(found(LibraryFilter(statuses = setOf(LibraryStatusFilter.IN_PROGRESS))))
        }

    @Test
    fun playableTable() {
        val available = FeedAvailability.Available
        val gone = FeedAvailability.Unavailable(UnavailableReason.entries.first())
        val expected =
            mapOf(
                ItemKind.Video to true,
                ItemKind.PodcastEpisode to true,
                ItemKind.LocalMedia to true,
                ItemKind.Article to false,
                ItemKind.Link to false,
                ItemKind.Show to false,
                ItemKind.Unknown("x") to false,
            )
        for ((kind, playable) in expected) {
            assertEquals(playable, item(kind, available).playable, "$kind")
            assertFalse(item(kind, gone).playable, "$kind unavailable")
        }
        assertTrue(item(ItemKind.Video, available).playable)
    }

    private fun item(
        kind: ItemKind,
        availability: FeedAvailability,
    ) = FeedItem(
        id = "i",
        title = "t",
        kind = kind,
        source = SourceCatalog.lookup("web", kind),
        pictureAddress = null,
        length = null,
        progress = Progress.None,
        savedAt = 0,
        savedAgo = SavedAgo.JustNow,
        hasNotes = false,
        availability = availability,
        cursor = FeedCursor(0, "i"),
    )
}
