package app.metime.core.feed

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.fakes.LibraryFixtures
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.library.model.ContentItem
import app.metime.core.library.model.toDomain
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * T094 (SC-011): 500 deletes with random undos and restarts in the middle of undo offers. Every
 * undone item is exactly as it was, every deleted item stays marked, and the history totals by kind
 * and source (what Insights will count) never change.
 */
class DeleteUndoStressTest {
    private val platform = TestPlatformServices()
    private var core = AppCore(platform.services)

    @AfterTest
    fun tearDown() = core.close()

    private suspend fun restart() {
        core.close()
        core = AppCore(platform.services)
        assertIs<StartupState.Ready>(core.start())
    }

    private fun items(): Map<String, ContentItem> =
        core.connection.database.contentItemQueries
            .listBySavedAt(10_000, 0)
            .executeAsList()
            .map { it.toDomain() }
            .associateBy { it.id }

    /** Event count and total time per (kind, source), as Insights will see them. */
    private fun historyTotals(): Map<Pair<String, String>, Pair<Int, Long>> {
        val byItem = items()
        val events =
            core.connection.driver
                .executeQuery(
                    null,
                    "SELECT item_id, coalesce(duration_seconds, 0) FROM engagement_event",
                    { c ->
                        app.cash.sqldelight.db.QueryResult.Value(
                            buildList { while (c.next().value) add(c.getString(0)!! to c.getLong(1)!!) },
                        )
                    },
                    0,
                ).value
        return events
            .groupBy { byItem.getValue(it.first).let { item -> item.kind.raw to item.source } }
            .mapValues { (_, events) -> events.size to events.sumOf { it.second } }
    }

    @Test
    fun fiveHundredDeletesWithUndosAndRestartsLoseNothing() =
        runTest {
            assertIs<StartupState.Ready>(core.start())
            LibraryFixtures.populate(core.connection, items = 600, longTitles = false)
            val original = items()
            val totals = historyTotals()
            val random = Random(2026)
            val deleted = mutableSetOf<String>()
            val restored = mutableSetOf<String>()
            val ids = original.keys.shuffled(random).take(500)

            for (id in ids) {
                assertEquals(DeleteResult.Deleted, core.items.delete(id))
                deleted += id
                when (random.nextInt(4)) {
                    0 -> {
                        assertEquals(UndoResult.Restored, core.items.undoDelete(id))
                        deleted -= id
                        restored += id
                    }
                    1 -> restart() // The app closed while the undo offer was showing: it stays deleted.
                }
            }
            restart()

            val now = items()
            deleted.forEach { assertNotNull(now.getValue(it).deletedAt, "stays marked") }
            restored.forEach { id ->
                val back = now.getValue(id)
                assertNull(back.deletedAt)
                assertEquals(
                    original.getValue(id).copy(updatedAt = back.updatedAt, identityKey = back.identityKey),
                    back,
                    "unchanged",
                )
            }
            assertEquals(original.size, now.size, "nothing removed")
            assertEquals(totals, historyTotals(), "history totals unchanged")
        }
}
