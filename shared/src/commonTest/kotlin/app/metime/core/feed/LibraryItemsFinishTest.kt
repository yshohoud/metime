package app.metime.core.feed

import app.metime.core.fakes.watch
import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.ItemState
import app.metime.core.open.OpenTestSupport
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** T007 (FR-040, FR-041, research R7): the user marks items finished and not finished. */
class LibraryItemsFinishTest {
    private val t = OpenTestSupport()

    @AfterTest
    fun tearDown() = t.close()

    /** The user opens [id] and reads it for [seconds] (after finishing it: the state stays finished). */
    private suspend fun timeSpent(
        id: String,
        seconds: Long,
    ) {
        t.advance("1s") // after the finish, so the history's order is certain
        t.read(id, seconds)
    }

    @Test
    fun markingFinishedSetsTheStateAndRecordsAnEvent() =
        runTest {
            t.start()
            val id = t.add()
            assertEquals(ChangeResult.Changed, t.core.items.markFinished(id))
            assertEquals(ItemState.Finished, t.row(id).state)
            assertEquals(listOf("finished"), t.eventTypes(id))
            assertEquals(ChangeResult.Unchanged, t.core.items.markFinished(id), "already finished")
            assertEquals(listOf("finished"), t.eventTypes(id))
        }

    @Test
    fun notFinishedGoesBackToUnplayedWhenNothingWasRead() =
        runTest {
            t.start()
            val id = t.add()
            t.core.items.markFinished(id)
            timeSpent(id, 9)
            assertEquals(ChangeResult.Changed, t.core.items.markNotFinished(id))
            assertEquals(ItemState.Unplayed, t.row(id).state)
            assertEquals(listOf("finished", "opened", "time_spent"), t.eventTypes(id), "nothing recorded, history kept")
        }

    @Test
    fun notFinishedGoesBackToInProgressAfterTenSecondsOrWithProgress() =
        runTest {
            t.start()
            val read = t.add("https://example.com/read")
            t.core.items.markFinished(read)
            timeSpent(read, 10)
            t.core.items.markNotFinished(read)
            assertEquals(ItemState.InProgress, t.row(read).state)

            val watched =
                t.add(
                    "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
                    source = "youtube",
                    kind = ItemKind.Video,
                    durationSeconds = 300,
                )
            t.core.watch(watched, 120, length = 300)
            assertEquals(ChangeResult.Changed, t.core.items.markFinished(watched))
            assertEquals(ItemState.Finished, t.row(watched).state)
            t.core.items.markNotFinished(watched)
            assertEquals(ItemState.InProgress, t.row(watched).state)
            assertEquals(120, t.row(watched).progressSeconds)
        }

    @Test
    fun onlyFinishedItemsCanBeMarkedNotFinished() =
        runTest {
            t.start()
            val id = t.add()
            assertEquals(ChangeResult.Unchanged, t.core.items.markNotFinished(id))
            assertEquals(ItemState.Unplayed, t.row(id).state)
        }

    @Test
    fun aStateFromANewerVersionIsLeftAlone() =
        runTest {
            t.start()
            val id = t.add()
            // A newer version's state: today's app can't write it, so it is written directly.
            t.core.connection.driver.execute(null, "UPDATE content_item SET state = 'paused_forever' WHERE id = ?", 1) {
                bindString(0, id)
            }
            assertEquals(ChangeResult.Unchanged, t.core.items.markFinished(id))
            assertEquals(ChangeResult.Unchanged, t.core.items.markNotFinished(id))
            assertEquals(ItemState.Unknown("paused_forever"), t.row(id).state)
            assertEquals(emptyList(), t.eventTypes(id))
        }

    @Test
    fun deletedOrMissingItemsAreNotFound() =
        runTest {
            t.start()
            val id = t.add()
            t.core.items.delete(id)
            assertEquals(ChangeResult.NotFound, t.core.items.markFinished(id))
            assertEquals(ChangeResult.NotFound, t.core.items.markNotFinished("00000000-0000-4000-8000-00000000dead"))
        }

    @Test
    fun aFailedWriteChangesNothing() =
        runTest {
            t.start()
            val id = t.add()
            t.failures.failWhen = { it.trimStart().startsWith("INSERT") }
            assertIs<ChangeResult.Failed>(t.core.items.markFinished(id))
            t.failures.failWhen = null
            assertEquals(ItemState.Unplayed, t.row(id).state)
            assertEquals(emptyList(), t.eventTypes(id))
        }
}
