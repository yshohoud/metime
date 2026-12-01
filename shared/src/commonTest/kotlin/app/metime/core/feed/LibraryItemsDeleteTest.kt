package app.metime.core.feed

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.capture.CaptureOutcome
import app.metime.core.capture.SharePayload
import app.metime.core.fakes.LibraryFixtures
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.fakes.testDriverFactory
import app.metime.core.library.model.LookupPurpose
import app.metime.core.library.model.toDomain
import app.metime.core.library.model.toRow
import app.metime.core.platform.DatabaseDriverFactory
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okio.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T091 (FR-028–FR-031, research.md R10): deleting marks the item and keeps it whole; undo brings it back exactly. */
class LibraryItemsDeleteTest {
    /** Fails item updates with a full disk while [failures] > 0. */
    private class FailingUpdates(
        private val real: DatabaseDriverFactory,
    ) : DatabaseDriverFactory by real {
        var failures = 0

        override fun open(
            db: Path,
            foreignKeys: Boolean,
        ): SqlDriver {
            val delegate = real.open(db, foreignKeys)
            return object : SqlDriver by delegate {
                override fun execute(
                    identifier: Int?,
                    sql: String,
                    parameters: Int,
                    binders: (SqlPreparedStatement.() -> Unit)?,
                ): QueryResult<Long> {
                    if (failures > 0 && "deleted_at =" in sql) {
                        failures--
                        error("[SQLITE_FULL] database or disk is full")
                    }
                    return delegate.execute(identifier, sql, parameters, binders)
                }
            }
        }
    }

    private val drivers = FailingUpdates(testDriverFactory())
    private val platform = TestPlatformServices(drivers = drivers)
    private val core = AppCore(platform.services)

    @AfterTest
    fun tearDown() = core.close()

    private suspend fun shared(link: String): String {
        assertIs<StartupState.Ready>(core.start())
        return assertIs<CaptureOutcome.Saved>(core.capture.capture(SharePayload(text = link))).itemId
    }

    private fun row(id: String) =
        core.connection.database.contentItemQueries
            .selectById(id)
            .executeAsOne()
            .toDomain()

    private fun lookups(id: String) =
        core.connection.database.detailsLookupQueries
            .forItem(id)
            .executeAsList()

    private suspend fun changesDuring(action: suspend () -> Unit) =
        withContext(Dispatchers.Default) {
            val change =
                async(start = CoroutineStart.UNDISPATCHED) { withTimeout(5_000) { core.libraryFeed.changes.first() } }
            action()
            change.await()
        }

    @Test
    fun deletingMarksTheItemCancelsItsLookupAndKeepsEverythingElse() =
        runTest {
            val id = shared("Shared text https://example.com/a")
            core.connection.database.noteQueries
                .insert(LibraryFixtures.note(1, id).toRow())
            val before = row(id)
            changesDuring { assertEquals(DeleteResult.Deleted, core.items.delete(id)) }

            val after = row(id)
            assertNotNull(after.deletedAt)
            assertEquals(before.copy(deletedAt = after.deletedAt, updatedAt = after.updatedAt), after, "complete")
            assertTrue(lookups(id).isEmpty(), "its lookup is cancelled")
            assertEquals(
                1,
                core.connection.database.noteQueries
                    .listByItem(id)
                    .executeAsList()
                    .size,
            )
            assertEquals(
                1,
                core.connection.database.engagementEventQueries
                    .listByItem(id)
                    .executeAsList()
                    .size,
            )
            assertTrue(
                core.libraryFeed
                    .firstPage()
                    .items
                    .none { it.id == id },
            )
        }

    @Test
    fun undoBringsTheItemBackInPlaceAndQueuesItsLookupAgain() =
        runTest {
            val older = shared("https://example.com/older")
            platform.clock.advance(kotlin.time.Duration.parse("1m"))
            val id = shared("https://example.com/a")
            platform.clock.advance(kotlin.time.Duration.parse("1m"))
            shared("https://example.com/newer")
            val before = row(id)
            val order =
                core.libraryFeed
                    .firstPage()
                    .items
                    .map { it.id }
            core.items.delete(id)
            platform.clock.advance(kotlin.time.Duration.parse("5s"))

            changesDuring { assertEquals(UndoResult.Restored, core.items.undoDelete(id)) }
            assertEquals(before.copy(updatedAt = row(id).updatedAt), row(id), "back exactly")
            assertEquals(
                order,
                core.libraryFeed
                    .firstPage()
                    .items
                    .map { it.id },
                "in the same place",
            )
            val lookup = lookups(id).single()
            assertEquals(LookupPurpose.Details.raw, lookup.purpose)
            assertTrue(lookup.next_attempt_at <= core.nowMillis(), "due now")
            assertTrue(older != id)
        }

    @Test
    fun aDeletedLinkCanBeSavedAgainAndUndoStillWorks() =
        runTest {
            val id = shared("https://example.com/a")
            core.items.delete(id)
            val again =
                assertIs<CaptureOutcome.Saved>(
                    core.capture.capture(SharePayload(text = "https://example.com/a")),
                ).itemId
            assertTrue(again != id, "a new item (FR-032)")
            assertEquals(UndoResult.Restored, core.items.undoDelete(id), "the old one comes back too")
            assertNull(row(id).deletedAt)
        }

    @Test
    fun unknownItemsAreNotFound() =
        runTest {
            assertIs<StartupState.Ready>(core.start())
            assertEquals(DeleteResult.NotFound, core.items.delete("00000000-0000-4000-8000-000000000000"))
            assertEquals(UndoResult.NotFound, core.items.undoDelete("00000000-0000-4000-8000-000000000000"))
        }

    @Test
    fun aFailedWriteChangesNothing() =
        runTest {
            val id = shared("https://example.com/a")
            drivers.failures = 1
            assertIs<DeleteResult.Failed>(core.items.delete(id))
            assertNull(row(id).deletedAt)
            assertEquals(1, lookups(id).size, "its lookup is still there")
        }

    /** Batch 8 review: an identity learned from a lookup survives delete and undo (FR-011, SC-003). */
    @Test
    fun undoKeepsAnIdentityTheItemLearned() =
        runTest {
            val id = shared("https://t.co/abc123")
            core.connection.driver.execute(
                null,
                "UPDATE content_item SET identity_key = 'youtube:dQw4w9WgXcQ' WHERE id = ?",
                1,
            ) {
                bindString(0, id)
            }
            core.items.delete(id)
            assertEquals(UndoResult.Restored, core.items.undoDelete(id))
            assertEquals(
                CaptureOutcome.AlreadySaved(id),
                core.capture.capture(SharePayload(text = "https://youtu.be/dQw4w9WgXcQ")),
            )
        }

    /** Batch 8 review: an older row breaking a newer rule makes Undo fail visibly, never crash. */
    @Test
    fun anUndoThatCantBeValidatedFailsWithoutThrowing() =
        runTest {
            val id = shared("https://example.com/a")
            core.items.delete(id)
            core.connection.driver.execute(
                null,
                "UPDATE content_item SET progress_seconds = 500, duration_seconds = 10 WHERE id = ?",
                1,
            ) { bindString(0, id) }
            assertIs<UndoResult.Failed>(core.items.undoDelete(id))
            assertNotNull(row(id).deletedAt, "still deleted")
        }
}
