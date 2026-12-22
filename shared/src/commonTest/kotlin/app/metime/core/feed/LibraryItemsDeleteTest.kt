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
import app.metime.core.fakes.exported
import app.metime.core.fakes.feedItemOrNull
import app.metime.core.fakes.testDriverFactory
import app.metime.core.library.model.toRow
import app.metime.core.lookup.LookupRequest
import app.metime.core.lookup.LookupStep
import app.metime.core.lookup.ok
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

    /** The lookups due now for [id] (handing them out, as the app's lookup runner does). */
    private suspend fun dueLookups(id: String) = core.lookups.due().filter { it.itemId == id }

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
            // The app has no notes API yet (nothing in commonMain writes a note), so the note is written directly.
            core.connection.database.noteQueries
                .insert(LibraryFixtures.note(1, id).toRow())
            assertNotNull(core.lookups.nextDueAt(), "its lookup is waiting")
            val before = core.exported().item(id)
            changesDuring { assertEquals(DeleteResult.Deleted, core.items.delete(id)) }

            assertNull(core.feedItemOrNull(id), "gone from the Library")
            val exported = core.exported()
            assertNull(exported.itemOrNull(id), "and from the export's items")
            val deleted = assertNotNull(exported.deleted(id), "its history is kept")
            assertEquals(1, deleted.events.size)
            assertEquals(listOf(before.kind, before.source), listOf(deleted.kind, deleted.source))
            assertNull(core.lookups.nextDueAt(), "its lookup is cancelled")

            // Kept whole: Undo brings back everything, its note included.
            assertEquals(UndoResult.Restored, core.items.undoDelete(id))
            val after = core.exported().item(id)
            assertEquals(before.copy(updatedAt = after.updatedAt), after, "complete")
            assertEquals(1, after.notes.size)
            assertEquals(1, core.exported().events(id).size)
        }

    @Test
    fun undoBringsTheItemBackInPlaceAndQueuesItsLookupAgain() =
        runTest {
            val older = shared("https://example.com/older")
            platform.clock.advance(kotlin.time.Duration.parse("1m"))
            val id = shared("https://example.com/a")
            platform.clock.advance(kotlin.time.Duration.parse("1m"))
            shared("https://example.com/newer")
            val before = core.exported().item(id)
            val order =
                core.libraryFeed
                    .firstPage()
                    .items
                    .map { it.id }
            core.items.delete(id)
            platform.clock.advance(kotlin.time.Duration.parse("5s"))

            changesDuring { assertEquals(UndoResult.Restored, core.items.undoDelete(id)) }
            val after = core.exported().item(id)
            assertEquals(before.copy(updatedAt = after.updatedAt), after, "back exactly")
            assertEquals(
                order,
                core.libraryFeed
                    .firstPage()
                    .items
                    .map { it.id },
                "in the same place",
            )
            val lookup = dueLookups(id).single()
            assertTrue(lookup.step != LookupStep.KEEP_PICTURE, "its details lookup, due now")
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
            assertNotNull(core.feedItemOrNull(id), "back in the Library")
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
            assertNotNull(core.feedItemOrNull(id), "still in the Library")
            assertEquals(1, dueLookups(id).size, "its lookup is still there")
        }

    /** Batch 8 review: an identity learned from a lookup survives delete and undo (FR-011, SC-003). */
    @Test
    fun undoKeepsAnIdentityTheItemLearned() =
        runTest {
            val id = shared("https://t.co/abc123")
            // The short link's lookup follows it to the video: the item learns the video's identity.
            var request: LookupRequest? = dueLookups(id).single()
            while (request != null) {
                request =
                    core.lookups
                        .complete(
                            request,
                            ok("<title>A video</title>", finalUrl = "https://www.youtube.com/watch?v=dQw4w9WgXcQ"),
                        ).next
            }
            assertEquals(
                CaptureOutcome.AlreadySaved(id),
                core.capture.capture(SharePayload(text = "https://youtu.be/dQw4w9WgXcQ")),
                "learned",
            )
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
            // A row breaking a newer rule (progress past the end): today's app can't write it, so it is
            // written directly.
            core.connection.driver.execute(
                null,
                "UPDATE content_item SET progress_seconds = 500, duration_seconds = 10 WHERE id = ?",
                1,
            ) { bindString(0, id) }
            assertIs<UndoResult.Failed>(core.items.undoDelete(id))
            assertNull(core.feedItemOrNull(id), "still deleted")
            assertNotNull(core.exported().deleted(id), "still deleted")
        }
}
