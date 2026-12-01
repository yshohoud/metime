package app.metime.core.feed

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.capture.CaptureCore
import app.metime.core.capture.CaptureOutcome
import app.metime.core.capture.SharePayload
import app.metime.core.fakes.LibraryFixtures
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.library.model.ContentItem
import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.toRow
import app.metime.core.lookup.FetchResponse
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T005: keyset pages, newest first, every item once (FR-001, FR-002, FR-004; contracts/library-feed-api.md). */
class LibraryFeedTest {
    private val platform = TestPlatformServices()
    private val core = AppCore(platform.services)

    @AfterTest
    fun tearDown() = core.close()

    private suspend fun open(): LibraryFeed {
        assertIs<StartupState.Ready>(core.start())
        return core.libraryFeed
    }

    private fun item(
        n: Int,
        savedAt: Long,
    ): ContentItem = LibraryFixtures.item(n, longTitle = false).copy(savedAt = savedAt)

    private fun insert(vararg items: ContentItem) {
        val db = core.connection.database
        db.transaction { items.forEach { db.contentItemQueries.insert(it.toRow()) } }
    }

    /** Every item, page by page, from the top. */
    private suspend fun LibraryFeed.all(limit: Int = LibraryFeed.PAGE_SIZE): List<FeedItem> {
        val out = mutableListOf<FeedItem>()
        var page = firstPage(limit)
        out += page.items
        while (true) {
            val next = page.next ?: break
            page = pageAfter(next, limit)
            out += page.items
        }
        return out
    }

    @Test
    fun anEmptyLibraryHasAnEmptyFirstPage() =
        runTest {
            val page = open().firstPage()
            assertTrue(page.items.isEmpty())
            assertNull(page.next)
        }

    @Test
    fun theFirstPageHoldsTheNewestItems() =
        runTest {
            val feed = open()
            LibraryFixtures.populate(core.connection, items = 100, longTitles = false)
            val page = feed.firstPage()
            assertEquals(LibraryFeed.PAGE_SIZE, page.items.size)
            // populate() saves item n at BASE_TIME + n, so the newest is item 100.
            assertEquals(LibraryFixtures.id(100, 1), page.items.first().id)
            assertEquals(LibraryFixtures.id(41, 1), page.items.last().id)
        }

    @Test
    fun pagesCoverTenThousandItemsWithoutGapsOrRepeats() =
        runTest {
            val feed = open()
            LibraryFixtures.populate(core.connection, items = 10_000, longTitles = false)
            val all = feed.all()
            assertEquals(10_000, all.size)
            assertEquals(10_000, all.map { it.id }.toSet().size)
            assertTrue(all.zipWithNext().all { (a, b) -> a.savedAt >= b.savedAt })
        }

    @Test
    fun itemsSavedAtTheSameMomentAreOrderedByIdDescendingAndStayStable() =
        runTest {
            val feed = open()
            val same = 1_764_000_500_000L
            insert(*(1..7).map { item(it, same) }.toTypedArray())
            val first = feed.all(limit = 3).map { it.id }
            val second = feed.all(limit = 2).map { it.id }
            assertEquals(first.sortedDescending(), first)
            assertEquals(first, second)
        }

    @Test
    fun anItemAddedWhilePagingAppearsOnlyAtTheTop() =
        runTest {
            val feed = open()
            insert(*(1..10).map { item(it, 1_000L + it) }.toTypedArray())
            val firstPage = feed.firstPage(limit = 4)
            insert(item(99, 5_000L))
            val rest = mutableListOf<FeedItem>()
            var cursor = firstPage.next
            while (cursor != null) {
                val page = feed.pageAfter(cursor, limit = 4)
                rest += page.items
                cursor = page.next
            }
            val ids = (firstPage.items + rest).map { it.id }
            assertEquals(10, ids.size)
            assertEquals(10, ids.toSet().size)
            assertEquals(
                LibraryFixtures.id(99, 1),
                feed
                    .firstPage(limit = 4)
                    .items
                    .first()
                    .id,
            )
        }

    @Test
    fun pagesThroughReturnsEverythingDownToTheAnchorThenFillsBelow() =
        runTest {
            val feed = open()
            insert(*(1..20).map { item(it, 1_000L + it) }.toTypedArray())
            val all = feed.all()
            val anchor = all[7]
            val page = feed.pagesThrough(anchor.cursor, limit = 5)
            assertEquals(all.take(13).map { it.id }, page.items.map { it.id })
            assertEquals(all[12].cursor, page.next)
        }

    @Test
    fun pagesThroughStillWorksWhenTheAnchorItemWasRemoved() =
        runTest {
            val feed = open()
            insert(*(1..20).map { item(it, 1_000L + it) }.toTypedArray())
            val all = feed.all()
            val anchor = all[7]
            core.connection.database.contentItemQueries
                .deleteById(anchor.id)
            val page = feed.pagesThrough(anchor.cursor, limit = 5)
            val expected = (all.take(7) + all.subList(8, 13)).map { it.id }
            assertEquals(expected, page.items.map { it.id })
        }

    @Test
    fun pageBeforeReturnsTheNewerItemsClosestToTheCursorNewestFirst() =
        runTest {
            val feed = open()
            insert(*(1..20).map { item(it, 1_000L + it) }.toTypedArray())
            val all = feed.all()
            val page = feed.pageBefore(all[10].cursor, limit = 4)
            assertEquals(all.subList(6, 10).map { it.id }, page.items.map { it.id })
            assertEquals(all[6].cursor, page.previous)
            val top = feed.pageBefore(all[3].cursor, limit = 4)
            assertEquals(all.take(3).map { it.id }, top.items.map { it.id })
            assertNull(top.previous)
        }

    @Test
    fun theLastPageHasNoNext() =
        runTest {
            val feed = open()
            insert(*(1..5).map { item(it, 1_000L + it) }.toTypedArray())
            val page = feed.firstPage(limit = 5)
            assertEquals(5, page.items.size)
            // A full last page may still report a next cursor; the page after it is empty and ends.
            val after = page.next?.let { feed.pageAfter(it, limit = 5) }
            assertTrue(after == null || (after.items.isEmpty() && after.next == null))
            assertNull(feed.firstPage(limit = 10).next)
        }

    @Test
    fun limitsBelowOneAreRejected() =
        runTest {
            val feed = open()
            kotlin.test.assertFailsWith<IllegalArgumentException> { feed.firstPage(0) }
            kotlin.test.assertFailsWith<IllegalArgumentException> { feed.firstPage(-1) }
            kotlin.test.assertFailsWith<IllegalArgumentException> { feed.pageAfter(FeedCursor(0, "a"), 0) }
            kotlin.test.assertFailsWith<IllegalArgumentException> { feed.pageBefore(FeedCursor(0, "a"), 0) }
            kotlin.test.assertFailsWith<IllegalArgumentException> { feed.pagesThrough(FeedCursor(0, "a"), 0) }
        }

    @Test
    fun theNotesFlagReflectsNotes() =
        runTest {
            val feed = open()
            val withNote = item(1, 2_000L)
            val without = item(2, 1_000L)
            insert(withNote, without)
            core.connection.database.noteQueries
                .insert(LibraryFixtures.note(1, withNote.id).toRow())
            val items = feed.firstPage().items
            assertEquals(listOf(true, false), items.map { it.hasNotes })
        }

    @Test
    fun changesEmitWhenItemsOrNotesChange() =
        runTest {
            val feed = open()
            insert(item(1, 1_000L))
            val itemChange = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(5_000) { feed.changes.first() } }
            insert(item(2, 2_000L))
            itemChange.await()
            val noteChange = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(5_000) { feed.changes.first() } }
            core.connection.database.noteQueries
                .insert(LibraryFixtures.note(1, LibraryFixtures.id(1, 1)).toRow())
            noteChange.await()
        }

    /** Waits (on real time: the library thread is real) for the next change while [action] runs. */
    private suspend fun LibraryFeed.changesDuring(action: suspend () -> Unit) =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val change = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(5_000) { changes.first() } }
            action()
            change.await()
        }

    /** T071 (FR-013): a share, a drained share and an applied lookup each refresh the open Library. */
    @Test
    fun changesEmitAfterACaptureADrainAndALookup() =
        runTest {
            val feed = open()
            feed.changesDuring { core.capture.capture(SharePayload(text = "https://example.com/a")) }
            core.capture.inbox.write(SharePayload(text = "https://example.com/b"))
            feed.changesDuring { core.capture.drainInbox() }
            val request = core.lookups.due().first()
            feed.changesDuring {
                core.lookups.complete(
                    request,
                    FetchResponse.Body(
                        request.url,
                        200,
                        "text/html",
                        "<title>Found</title>".encodeToByteArray(),
                        false,
                    ),
                )
            }
        }

    /**
     * T071, research.md R11: a share saved by another process (the iOS Share Extension) reaches the
     * open Library when the app is told the library changed elsewhere.
     */
    @Test
    fun aSaveByAnotherProcessReachesTheOpenLibrary() =
        runTest {
            val feed = open()
            val extension = CaptureCore(platform.services)
            try {
                assertIs<CaptureOutcome.Saved>(extension.capture(SharePayload(text = "https://example.com/elsewhere")))
                extension.closeAndWait()
            } finally {
                extension.close()
            }
            feed.changesDuring { core.libraryChangedElsewhere() }
            assertEquals(
                "https://example.com/elsewhere",
                feed
                    .firstPage()
                    .items
                    .first()
                    .let { core.urlOf(it.id) },
            )
        }

    /** T071 (FR-014): a just-saved item is first, with its known title and the kind's placeholder. */
    @Test
    fun aJustSavedItemIsFirstWithItsTitleAndAPlaceholder() =
        runTest {
            val feed = open()
            insert(item(1, 1_000L))
            core.capture.capture(SharePayload(text = "https://example.com/new", subject = "A shared title"))
            val first = feed.firstPage().items.first()
            assertEquals("A shared title", first.title)
            assertNull(first.pictureAddress, "the kind's placeholder until a picture is found")
            assertNull(first.keptPicturePath)
        }

    /** T092 (FR-032): items marked as deleted are on no page, before or after, and not in pagesThrough. */
    @Test
    fun deletedItemsAreOnNoPage() =
        runTest {
            val feed = open()
            val items = (0 until 30).map { item(it, 1_000L + it) }
            insert(*items.toTypedArray())
            val deleted = items.filterIndexed { n, _ -> n % 3 == 0 }.map { it.id }.toSet()
            deleted.forEach { assertEquals(DeleteResult.Deleted, core.items.delete(it)) }

            val all = feed.all(limit = 4).map { it.id }
            assertEquals(20, all.size)
            assertTrue(all.none { it in deleted })
            val anchor = feed.all().last().cursor
            assertTrue(feed.pagesThrough(anchor, 4).items.none { it.id in deleted })
            val middle = feed.all()[10].cursor
            assertTrue(feed.pageBefore(middle, 50).items.none { it.id in deleted })
            assertEquals(20, core.libraryCounts().items, "counts leave them out too")
        }

    /** Edge case "Deleting the last item": the Library is empty again. */
    @Test
    fun deletingTheLastItemLeavesAnEmptyFirstPage() =
        runTest {
            val feed = open()
            insert(item(1, 1_000L))
            core.items.delete(item(1, 1_000L).id)
            assertTrue(feed.firstPage().items.isEmpty())
        }

    @Test
    fun unknownKindsFromNewerVersionsStillAppear() =
        runTest {
            val feed = open()
            insert(item(1, 1_000L).copy(kind = ItemKind.Unknown("hologram")))
            assertEquals(
                ItemKind.Unknown("hologram"),
                feed
                    .firstPage()
                    .items
                    .single()
                    .kind,
            )
        }
}

private fun AppCore.urlOf(id: String): String? =
    connection.database.contentItemQueries
        .selectById(id)
        .executeAsOne()
        .url
