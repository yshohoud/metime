package app.metime.core.fixtures

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.feed.FeedAvailability
import app.metime.core.feed.FeedItem
import app.metime.core.feed.ItemLength
import app.metime.core.feed.Progress
import app.metime.core.library.model.ItemKind
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** T016: the sample library has the variety the Library is tested against (research.md R12). */
class SampleLibraryTest {
    private val platform = TestPlatformServices()
    private val core =
        AppCore(platform.services).also { core ->
            core.testPictures =
                app.metime.core.feed
                    .TestPictureAddresses { it.startsWith("metime-sample://") }
        }

    @AfterTest
    fun tearDown() = core.close()

    @Test
    fun theSampleHasEveryKindStateAndSource() =
        runTest {
            assertIs<StartupState.Ready>(core.start())
            SampleLibrary.populate(core.connection, 1_000, newestSavedAt = platform.clock.current.toEpochMilliseconds())
            val items = mutableListOf<FeedItem>()
            var page = core.libraryFeed.firstPage(200)
            items += page.items
            while (page.next != null) {
                page = core.libraryFeed.pageAfter(page.next!!, 200)
                items += page.items
            }
            assertEquals(1_000, items.size)
            val kinds = items.map { it.kind }.toSet()
            listOf(ItemKind.Video, ItemKind.PodcastEpisode, ItemKind.Article, ItemKind.Link, ItemKind.LocalMedia)
                .forEach { assertTrue(it in kinds, it.raw) }
            assertTrue(kinds.any { it is ItemKind.Unknown })
            assertTrue(items.any { it.progress == Progress.Finished })
            assertTrue(items.any { it.progress is Progress.Partial })
            assertTrue(items.any { it.progress == Progress.None })
            assertTrue(items.any { it.hasNotes })
            assertTrue(items.any { it.availability is FeedAvailability.Unavailable })
            assertTrue(items.any { it.length is ItemLength.ReadingTime })
            assertTrue(items.any { !it.source.isKnown })
            val icons = items.map { it.source.icon }.toSet()
            assertTrue(icons.size >= 12, icons.toString())
            val withPictures = items.count { it.pictureAddress?.startsWith("metime-sample://") == true }
            assertTrue(withPictures in 300..367, "pictures: $withPictures")
            assertTrue(items.zipWithNext().any { (a, b) -> a.savedAt == b.savedAt }, "ties")
            assertTrue(items.any { it.title.any { c -> c in '؀'..'ۿ' } }, "right-to-left titles")
        }
}
