package app.metime.core.feed

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.fakes.LibraryFixtures
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.toRow
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

/**
 * FR-011 with a filter (FR-020): the slowest case, where nothing matches and every article's length
 * is read, so all 10,000 items are looked at. The time is printed; the assertion leaves room for
 * slow CI machines.
 */
class LibraryFilterPerformanceTest {
    private val platform = TestPlatformServices()
    private val core = AppCore(platform.services)

    @AfterTest
    fun tearDown() = core.close()

    @Test
    fun aFilterThatMatchesNothingInTenThousandItemsIsQuick() =
        runTest(timeout = 2.minutes) {
            assertIs<StartupState.Ready>(core.start())
            val db = core.connection.database
            db.transaction {
                for (n in 1..10_000) {
                    val article =
                        LibraryFixtures.item(n).copy(kind = ItemKind.Article, metadata = """{"word_count":900}""")
                    db.contentItemQueries.insert(article.toRow())
                }
            }
            val filter = LibraryFilter(lengths = setOf(LibraryLengthFilter.FROM_60_MIN))
            repeat(2) { core.libraryFeed.firstPage(filter = filter) }
            val took =
                measureTime {
                    assertTrue(
                        core.libraryFeed
                            .firstPage(filter = filter)
                            .items
                            .isEmpty(),
                    )
                }
            println("LIBRARY_FILTER 10,000 items, nothing matching: $took")
            assertTrue(took < 2.seconds, "took $took")
        }

    /** Every change reloads down to the card at the top of the screen, here the very last one. */
    @Test
    fun reloadingFromTheEndOfTenThousandUnknownLengthsIsQuick() =
        runTest(timeout = 2.minutes) {
            assertIs<StartupState.Ready>(core.start())
            val db = core.connection.database
            db.transaction {
                for (n in 1..10_000) {
                    val article = LibraryFixtures.item(n).copy(kind = ItemKind.Article, metadata = "{}")
                    db.contentItemQueries.insert(article.toRow())
                }
            }
            val filter = LibraryFilter(lengths = setOf(LibraryLengthFilter.FROM_60_MIN))
            val last = FeedCursor(savedAt = Long.MIN_VALUE, id = "", unknownLength = true)
            core.libraryFeed.pagesThrough(last, filter = filter)
            val took =
                measureTime {
                    assertEquals(
                        10_000,
                        core.libraryFeed
                            .pagesThrough(last, filter = filter)
                            .items.size,
                    )
                }
            println("LIBRARY_FILTER reload through 10,000 unknown lengths: $took")
            assertTrue(took < 4.seconds, "took $took")
        }
}
