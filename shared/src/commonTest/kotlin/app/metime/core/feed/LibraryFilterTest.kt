package app.metime.core.feed

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.capture.CaptureOutcome
import app.metime.core.capture.SharePayload
import app.metime.core.fakes.LibraryFixtures
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.fakes.feedItems
import app.metime.core.library.model.ContentItem
import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.toRow
import app.metime.core.lookup.LookupRequest
import app.metime.core.lookup.ok
import app.metime.core.open.OpenResult
import app.metime.core.shows.ShowType
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** Library filters (feature 002, FR-020): status, type and length, and paging within them. */
class LibraryFilterTest {
    private val platform = TestPlatformServices()
    private val core = AppCore(platform.services)

    @AfterTest
    fun tearDown() = core.close()

    private suspend fun open(): LibraryFeed {
        assertIs<StartupState.Ready>(core.start())
        return core.libraryFeed
    }

    /** Item [n] as a stored row, saved at 1,000 + [n]: for bulk performance fixtures and pure functions only. */
    private fun item(
        n: Int,
        kind: ItemKind = ItemKind.Video,
    ): ContentItem =
        LibraryFixtures.item(n, longTitle = false).copy(
            title = "Item $n",
            kind = kind,
            savedAt = 1_000L + n,
        )

    /** The user saves "Item [n]"; items are saved a millisecond apart, so the higher the number, the newer. */
    private suspend fun save(
        n: Int,
        kind: ItemKind = ItemKind.Video,
        seconds: Long? = null,
    ): String {
        platform.clock.advance(1.milliseconds)
        return core.items.add(NewItem(kind, "web", "https://example.com/item/$n", "Item $n", null, seconds))
    }

    /** The user shares article [n]; its page says it has [words] words, which the app's lookup reads. */
    private suspend fun saveArticle(
        n: Int,
        words: Long,
    ): String {
        platform.clock.advance(1.milliseconds)
        val id =
            assertIs<CaptureOutcome.Saved>(
                core.capture.capture(SharePayload(text = "https://example.com/item/$n")),
            ).itemId
        val page =
            """<html><head><meta property="og:type" content="article"><title>Item $n</title>""" +
                """<script type="application/ld+json">{"@type":"Article","wordCount":$words}</script></head></html>"""
        var request: LookupRequest? = core.lookups.due().single { it.itemId == id }
        while (request != null) request = core.lookups.complete(request, ok(page, finalUrl = request.url)).next
        return id
    }

    /** The user reads or watches [id] for ten seconds, finishes it, then marks it not finished: in progress. */
    private suspend fun start(id: String) {
        val session = assertIs<OpenResult.Opened>(core.opener.open(id)).session
        session.shown()
        platform.clock.advance(10.seconds)
        session.close()
        assertEquals(ChangeResult.Changed, core.items.markFinished(id))
        assertEquals(ChangeResult.Changed, core.items.markNotFinished(id))
    }

    private suspend fun finish(id: String) = assertEquals(ChangeResult.Changed, core.items.markFinished(id))

    /** Writes rows directly; only for bulk performance fixtures, too many to save one by one through the app. */
    private fun insert(items: List<ContentItem>) {
        val db = core.connection.database
        db.transaction { items.forEach { db.contentItemQueries.insert(it.toRow()) } }
    }

    private suspend fun LibraryFeed.titles(filter: LibraryFilter) = firstPage(filter = filter).items.map { it.title }

    private fun status(vararg of: LibraryStatusFilter) = LibraryFilter(statuses = of.toSet())

    private fun type(vararg of: LibraryTypeFilter) = LibraryFilter(types = of.toSet())

    private fun length(vararg of: LibraryLengthFilter) = LibraryFilter(lengths = of.toSet())

    @Test
    fun statusKeepsOnlyItemsInThatState() =
        runTest {
            val feed = open()
            save(1)
            start(save(2))
            finish(save(3))
            val newer = save(4)
            // A state from a newer version: today's app can't write it, so it is written directly.
            core.connection.driver.execute(null, "UPDATE content_item SET state = 'paused_by_v9' WHERE id = ?", 1) {
                bindString(0, newer)
            }
            assertEquals(listOf("Item 4", "Item 1"), feed.titles(status(LibraryStatusFilter.NOT_STARTED)))
            assertEquals(listOf("Item 2"), feed.titles(status(LibraryStatusFilter.IN_PROGRESS)))
            assertEquals(listOf("Item 3"), feed.titles(status(LibraryStatusFilter.FINISHED)))
            assertEquals(
                listOf("Item 3", "Item 2"),
                feed.titles(status(LibraryStatusFilter.FINISHED, LibraryStatusFilter.IN_PROGRESS)),
            )
        }

    @Test
    fun typeGroupsEveryKindTheAppKnows() =
        runTest {
            val feed = open()
            save(1, ItemKind.Video)
            save(2, ItemKind.Playlist)
            save(3, ItemKind.PodcastEpisode)
            save(4, ItemKind.Article)
            save(5, ItemKind.Link)
            // The app has no way to save a local file yet (no API writes local_ref), so it is written directly.
            platform.clock.advance(1.milliseconds)
            val at = platform.clock.current.toEpochMilliseconds()
            insert(
                listOf(
                    item(6, ItemKind.LocalMedia).copy(
                        source = "local_folder",
                        url = null,
                        identityKey = null,
                        localRef = "content://x/6",
                        savedAt = at,
                        createdAt = at,
                        updatedAt = at,
                    ),
                ),
            )
            // A kind from a newer version, saved through the app's own add (it keeps any kind it is given).
            save(7, ItemKind.Unknown("hologram"))
            assertEquals(listOf("Item 6", "Item 2", "Item 1"), feed.titles(type(LibraryTypeFilter.VIDEO)))
            assertEquals(listOf("Item 6", "Item 3"), feed.titles(type(LibraryTypeFilter.AUDIO)))
            assertEquals(listOf("Item 5", "Item 4"), feed.titles(type(LibraryTypeFilter.ARTICLE)))
            assertEquals(7, feed.titles(LibraryFilter.NONE).size)
        }

    @Test
    fun eachLengthIsInExactlyOneRange() =
        runTest {
            val feed = open()
            val seconds = listOf(1L, 599L, 600L, 1_799L, 1_800L, 3_599L, 3_600L, 90_000L)
            seconds.forEachIndexed { n, length -> save(n + 1, seconds = length) }
            assertEquals(listOf("Item 2", "Item 1"), feed.titles(length(LibraryLengthFilter.UNDER_10_MIN)))
            assertEquals(listOf("Item 4", "Item 3"), feed.titles(length(LibraryLengthFilter.FROM_10_TO_30_MIN)))
            assertEquals(listOf("Item 6", "Item 5"), feed.titles(length(LibraryLengthFilter.FROM_30_TO_60_MIN)))
            assertEquals(listOf("Item 8", "Item 7"), feed.titles(length(LibraryLengthFilter.FROM_60_MIN)))
        }

    @Test
    fun anArticlesLengthIsItsReadingTimeAndUnknownLengthsComeLast() =
        runTest {
            val feed = open()
            saveArticle(1, words = 450)
            saveArticle(2, words = 2250)
            save(3, ItemKind.Article)
            save(4, ItemKind.Video, seconds = null)
            val damaged = save(5, ItemKind.Article)
            // Damaged details (not JSON): today's app never writes them, so they are written directly.
            core.connection.driver.execute(null, "UPDATE content_item SET metadata = 'not json' WHERE id = ?", 1) {
                bindString(0, damaged)
            }
            assertEquals(
                ItemKind.Article,
                core.feedItems().first { it.title == "Item 1" }.kind,
                "the lookup found an article",
            )
            val unknown = listOf("Item 5", "Item 4", "Item 3")
            assertEquals(listOf("Item 1") + unknown, feed.titles(length(LibraryLengthFilter.UNDER_10_MIN)))
            assertEquals(listOf("Item 2") + unknown, feed.titles(length(LibraryLengthFilter.FROM_10_TO_30_MIN)))
            assertEquals(unknown, feed.titles(length(LibraryLengthFilter.FROM_60_MIN)))
            val all = LibraryFilter(lengths = LibraryLengthFilter.entries.toSet())
            assertEquals(listOf("Item 2", "Item 1") + unknown, feed.titles(all))

            // Their cards say so, but only while filtering by length.
            val shown = feed.firstPage(filter = all).items
            assertEquals(unknown, shown.filter { it.length == ItemLength.Unknown }.map { it.title })
            assertTrue(feed.firstPage().items.none { it.length == ItemLength.Unknown })
            // A card's identity changes with its section, so the list doesn't follow an item that moves.
            assertTrue(shown.all { (it.listKey == it.id) == (it.length != ItemLength.Unknown) })
        }

    /** The other groups still narrow the items whose length isn't known. */
    @Test
    fun unknownLengthsStillHaveToMatchTheOtherGroups() =
        runTest {
            val feed = open()
            save(1, ItemKind.Video, seconds = 60)
            save(2, ItemKind.Video)
            save(3, ItemKind.Article)
            save(4, ItemKind.Show)
            val short = length(LibraryLengthFilter.UNDER_10_MIN)
            assertEquals(listOf("Item 1", "Item 4", "Item 3", "Item 2"), feed.titles(short))
            assertEquals(listOf("Item 1", "Item 2"), feed.titles(short.toggling(LibraryTypeFilter.VIDEO)))
        }

    /** Every third item's length is known; the rest follow all of those, however the pages fall. */
    @Test
    fun pagesRunFromKnownLengthsIntoUnknownOnesWithNoGapsOrRepeats() =
        runTest {
            val feed = open()
            for (n in 1..20) save(n, seconds = if (n % 3 == 0) 60L else null)
            val filter = length(LibraryLengthFilter.UNDER_10_MIN)
            val (known, unknown) = (20 downTo 1).partition { it % 3 == 0 }
            val expected = (known + unknown).map { "Item $it" }

            // 2 and 3 end a page exactly where the known lengths end; 4 and 7 run across it.
            for (limit in listOf(1, 2, 3, 4, 7, 20, 60)) {
                val down = mutableListOf<FeedItem>()
                var page = feed.firstPage(limit, filter)
                down += page.items
                while (true) {
                    page = feed.pageAfter(page.next ?: break, limit, filter)
                    down += page.items
                }
                assertEquals(expected, down.map { it.title }, "down, $limit at a time")

                val up = mutableListOf<FeedItem>()
                var before = feed.pageBefore(down.last().cursor, limit, filter)
                up.addAll(0, before.items)
                while (true) {
                    before = feed.pageBefore(before.previous ?: break, limit, filter)
                    up.addAll(0, before.items)
                }
                assertEquals(expected.dropLast(1), up.map { it.title }, "up, $limit at a time")

                down.forEachIndexed { n, anchor ->
                    val through = feed.pagesThrough(anchor.cursor, limit, filter)
                    assertEquals(
                        expected.take(n + 1 + limit),
                        through.items.map { it.title },
                        "through $n, $limit more",
                    )
                }
            }
        }

    @Test
    fun groupsNarrowEachOther() =
        runTest {
            val feed = open()
            start(save(1, ItemKind.PodcastEpisode, 300))
            start(save(2, ItemKind.PodcastEpisode, 3_000))
            finish(save(3, ItemKind.PodcastEpisode, 300))
            start(save(4, ItemKind.Video, 300))
            val filter =
                LibraryFilter(
                    setOf(LibraryStatusFilter.IN_PROGRESS),
                    setOf(LibraryTypeFilter.AUDIO),
                    setOf(LibraryLengthFilter.UNDER_10_MIN),
                )
            assertEquals(listOf("Item 1"), feed.titles(filter))
        }

    /** One item in 700 matches, so a page needs several reads of the library. */
    @Test
    fun pagesOfAFilteredLibraryHaveNoGapsOrRepeats() =
        runTest {
            val feed = open()
            // Performance fixture: 5,000 items are too many to save one by one through the app.
            insert((1..5_000).map { item(it, if (it % 700 == 0) ItemKind.Article else ItemKind.Video) })
            val filter = type(LibraryTypeFilter.ARTICLE)
            val expected = (7 downTo 1).map { "Item ${it * 700}" }

            val first = feed.firstPage(3, filter)
            assertEquals(expected.take(3), first.items.map { it.title })
            val second = feed.pageAfter(first.next!!, 3, filter)
            assertEquals(expected.subList(3, 6), second.items.map { it.title })
            val third = feed.pageAfter(second.next!!, 3, filter)
            assertEquals(expected.drop(6), third.items.map { it.title })
            assertNull(third.next)

            val before = feed.pageBefore(third.items.first().cursor, 3, filter)
            assertEquals(expected.subList(3, 6), before.items.map { it.title })
            assertEquals(before.items.first().cursor, before.previous)

            val through = feed.pagesThrough(second.items.first().cursor, 2, filter)
            assertEquals(expected.take(6), through.items.map { it.title })
            assertEquals(second.items.last().cursor, through.next)
        }

    /** The item at the top of the screen is finished while "In progress" is on: its neighbours stay. */
    @Test
    fun reloadingThroughAnItemThatStoppedMatchingKeepsThePlace() =
        runTest {
            val feed = open()
            for (n in 1..6) start(save(n))
            val filter = status(LibraryStatusFilter.IN_PROGRESS)
            val anchor = feed.firstPage(filter = filter).items[2]
            finish(anchor.id)
            val page = feed.pagesThrough(anchor.cursor, 2, filter)
            assertEquals(listOf("Item 6", "Item 5", "Item 3", "Item 2"), page.items.map { it.title })
        }

    @Test
    fun aFilterNothingMatchesGivesAnEmptyLastPage() =
        runTest {
            val feed = open()
            for (n in 1..1_200) save(n)
            val page = feed.firstPage(filter = status(LibraryStatusFilter.FINISHED))
            assertTrue(page.items.isEmpty())
            assertNull(page.next)
        }

    @Test
    fun aShowIsFoundByWhatItsFeedHolds() {
        assertEquals(setOf(LibraryTypeFilter.AUDIO), typesOf(ItemKind.Show, ShowType.PODCAST))
        assertEquals(setOf(LibraryTypeFilter.ARTICLE), typesOf(ItemKind.Show, ShowType.BLOG))
        assertEquals(emptySet(), typesOf(ItemKind.Show, ShowType.PENDING))
    }

    @Test
    fun aShowsStatusComesFromItsEpisodes() {
        val show = item(1, ItemKind.Show)
        assertEquals(LibraryStatusFilter.NOT_STARTED, statusOf(show, null))
        assertEquals(LibraryStatusFilter.NOT_STARTED, statusOf(show, ShowPlayback(5, 0, 0)))
        assertEquals(LibraryStatusFilter.IN_PROGRESS, statusOf(show, ShowPlayback(5, 1, 0)))
        assertEquals(LibraryStatusFilter.IN_PROGRESS, statusOf(show, ShowPlayback(5, 2, 2)))
        assertEquals(LibraryStatusFilter.FINISHED, statusOf(show, ShowPlayback(5, 5, 5)))
    }

    @Test
    fun unknownLengthsAreBelowEveryKnownOne() {
        val known = FeedCursor(savedAt = 1, id = "a")
        val unknown = FeedCursor(savedAt = 9, id = "b", unknownLength = true)
        assertTrue(unknown.isBelow(known))
        assertFalse(known.isBelow(unknown))
        assertTrue(known.isBelow(FeedCursor(2, "a")))
        assertTrue(known.isBelow(FeedCursor(1, "b")))
        assertFalse(known.isBelow(known))
    }

    @Test
    fun choosingTwiceGoesBackToEverything() {
        val chosen = LibraryFilter.NONE.toggling(LibraryTypeFilter.VIDEO).toggling(LibraryStatusFilter.FINISHED)
        assertTrue(chosen.isActive)
        val cleared = chosen.toggling(LibraryStatusFilter.FINISHED).toggling(LibraryTypeFilter.VIDEO)
        assertFalse(cleared.isActive)
        assertEquals(LibraryFilter.NONE, cleared)
    }
}
