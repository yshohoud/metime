package app.metime.core.feed

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.ValidationException
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

/** T017 (core part): adding an item validates it and puts it at the top of the feed. */
class LibraryItemsTest {
    private val platform = TestPlatformServices()
    private val core = AppCore(platform.services)

    @AfterTest
    fun tearDown() = core.close()

    @Test
    fun anAddedItemAppearsAtTheTopOfTheFeed() =
        runTest {
            assertIs<StartupState.Ready>(core.start())
            core.items.add(NewItem(ItemKind.Video, "youtube", "https://example.com/1", "First", null, 60))
            platform.clock.advance(kotlin.time.Duration.parse("1s"))
            val id = core.items.add(NewItem(ItemKind.Article, "web", "https://example.com/2", "Second", null, null))
            val top =
                core.libraryFeed
                    .firstPage()
                    .items
                    .first()
            assertEquals(id, top.id)
            assertEquals("Second", top.title)
            assertEquals(platform.clock.current.toEpochMilliseconds(), top.savedAt)
        }

    @Test
    fun invalidItemsAreRejected() =
        runTest {
            assertIs<StartupState.Ready>(core.start())
            assertFailsWith<ValidationException> {
                core.items.add(NewItem(ItemKind.Video, "youtube", "not a url", "Title", null, null))
            }
            assertFailsWith<ValidationException> {
                core.items.add(NewItem(ItemKind.Video, "youtube", "https://example.com/1", "", null, null))
            }
        }
}
