package app.metime.core.capture

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.library.model.EnrichmentStatus
import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.LookupPurpose
import app.metime.core.library.model.toDomain
import app.metime.core.library.model.toRow
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** T024: saving a share in one transaction, durable first (FR-005, FR-007, contracts/capture-api.md). */
class CaptureServiceTest {
    private val platform = TestPlatformServices()
    private val core = AppCore(platform.services)

    @AfterTest
    fun tearDown() = core.close()

    private suspend fun started(): AppCore = core.also { assertIs<StartupState.Ready>(it.start()) }

    private fun items() =
        core.connection.database.contentItemQueries
            .listBySavedAt(100, 0)
            .executeAsList()
            .map { it.toDomain() }

    private fun inboxFiles() =
        platform.services.fileSystem.let { fs ->
            if (fs.exists(platform.locations.inboxDir)) fs.list(platform.locations.inboxDir) else emptyList()
        }

    @Test
    fun aShareIsSavedWithItsEventAndLookupInOneGo() =
        runTest {
            started()
            val outcome =
                core.capture.capture(
                    SharePayload(text = "Watch https://youtu.be/dQw4w9WgXcQ?si=x", subject = "Rick"),
                )
            val saved = assertIs<CaptureOutcome.Saved>(outcome)
            val item = items().single()
            assertEquals(saved.itemId, item.id)
            assertEquals("https://youtu.be/dQw4w9WgXcQ", item.url)
            assertEquals("youtube:dQw4w9WgXcQ", item.identityKey)
            assertEquals("youtube", item.source)
            assertEquals(ItemKind.Video, item.kind)
            assertEquals("Rick", item.title)
            assertEquals("Watch", item.sharedText)
            assertEquals(EnrichmentStatus.Pending, item.enrichmentStatus)
            assertEquals(platform.clock.current.toEpochMilliseconds(), item.savedAt)
            val events =
                core.connection.database.engagementEventQueries
                    .listByItem(item.id)
                    .executeAsList()
            assertEquals(listOf("saved"), events.map { it.type })
            val lookup =
                core.connection.database.detailsLookupQueries
                    .forItem(item.id)
                    .executeAsList()
                    .map { it.toDomain() }
                    .single()
            assertEquals(LookupPurpose.Details, lookup.purpose)
            assertEquals(0, lookup.attempts)
            assertTrue(lookup.nextAttemptAt <= platform.clock.current.toEpochMilliseconds())
            assertTrue(inboxFiles().isEmpty(), "the inbox entry is removed once saved")
        }

    @Test
    fun theSavedEventCarriesTheInboxEntryIdSoApplyingTwiceChangesNothing() =
        runTest {
            started()
            val entry = core.capture.inbox.write(SharePayload(text = "https://a.example/x"))
            val first = assertIs<CaptureOutcome.Saved>(core.capture.apply(entry))
            // As if the app stopped after the commit but before the file was deleted.
            core.capture.inbox.restore(entry)
            val second = assertIs<CaptureOutcome.Saved>(core.capture.apply(entry))
            assertEquals(first.itemId, second.itemId)
            assertEquals(1, items().size)
            assertEquals(
                entry.id,
                core.connection.database.engagementEventQueries
                    .listByItem(first.itemId)
                    .executeAsList()
                    .single()
                    .id,
            )
            assertTrue(inboxFiles().isEmpty())
        }

    @Test
    fun withTheLibraryClosedTheShareWaitsInTheInbox() =
        runTest {
            // start() not called: the library isn't open (for example while it's being migrated).
            val outcome = core.capture.capture(SharePayload(text = "https://a.example/x"))
            assertIs<CaptureOutcome.Queued>(outcome)
            assertEquals(
                1,
                core.capture.inbox
                    .pending()
                    .size,
            )
            started()
            // Opening the library applies what's waiting.
            assertEquals(1, items().size)
            assertTrue(
                core.capture.inbox
                    .pending()
                    .isEmpty(),
            )
        }

    @Test
    fun drainingAppliesEveryWaitingShareOldestFirst() =
        runTest {
            started()
            core.capture.inbox.write(SharePayload(text = "https://a.example/1"))
            core.capture.inbox.write(SharePayload(text = "https://a.example/2"))
            val report = core.capture.drainInbox()
            assertEquals(2, report.applied)
            assertEquals(setOf("https://a.example/1", "https://a.example/2"), items().map { it.url }.toSet())
        }

    @Test
    fun noLinkAndUnsupportedLinksSaveNothing() =
        runTest {
            started()
            assertIs<CaptureOutcome.NoLink>(core.capture.capture(SharePayload(text = "words only")))
            assertIs<CaptureOutcome.UnsupportedLink>(core.capture.capture(SharePayload(text = "ftp://a.example/f")))
            assertTrue(items().isEmpty())
            assertTrue(inboxFiles().isEmpty())
        }

    @Test
    fun aFailedInboxWriteIsReportedNotShownAsSaved() =
        runTest {
            started()
            // The inbox folder can't be created: a file is in its way.
            platform.services.fileSystem.write(platform.locations.inboxDir) { writeUtf8("x") }
            val failed =
                assertIs<CaptureOutcome.Failed>(core.capture.capture(SharePayload(text = "https://a.example/x")))
            assertEquals(CaptureFailure.STORAGE_ERROR, failed.reason)
            platform.freeSpace.bytes = 1_000
            val full = assertIs<CaptureOutcome.Failed>(core.capture.capture(SharePayload(text = "https://a.example/x")))
            assertEquals(CaptureFailure.OUT_OF_SPACE, full.reason)
            assertTrue(items().isEmpty())
        }

    /** Re-review M4: a link after long text is saved exactly, whatever the inbox keeps of the text. */
    @Test
    fun aLinkAfterLongTextIsSavedExactly() =
        runTest {
            started()
            val text = "x".repeat(19_990) + " https://example.com/article/42"
            assertIs<CaptureOutcome.Saved>(core.capture.capture(SharePayload(text = text)))
            assertEquals("https://example.com/article/42", items().single().url)
            core.capture.inbox.write(SharePayload(text = "y".repeat(25_000) + " https://example.com/b"))
            // Entries written by capture() keep the link apart; this one (raw) still has no link left.
            assertEquals(1, core.capture.drainInbox().quarantined)
        }

    private fun sql(
        statement: String,
        id: String,
    ) {
        core.connection.driver.execute(null, statement, 1) { bindString(0, id) }
    }

    private fun savedEvents() =
        core.connection.database.engagementEventQueries
            .count()
            .executeAsOne()

    /** T085 (FR-011, FR-012): the same video in another form is a repeat share of the same item. */
    @Test
    fun aRepeatShareInAnotherFormBumpsTheItemAndKeepsEverything() =
        runTest {
            started()
            val first =
                assertIs<CaptureOutcome.Saved>(
                    core.capture.capture(SharePayload(text = "Great talk https://www.youtube.com/watch?v=dQw4w9WgXcQ")),
                ).itemId
            // Watched part of it, wrote a note, and its details arrived.
            sql(
                "UPDATE content_item SET progress_seconds = 120, title = 'Found title', " +
                    "duration_seconds = 300 WHERE id = ?",
                first,
            )
            core.connection.database.noteQueries
                .insert(
                    app.metime.core.fakes.LibraryFixtures
                        .note(1, first)
                        .toRow(),
                )
            val before = items().single()
            platform.clock.advance(kotlin.time.Duration.parse("1h"))

            val again = core.capture.capture(SharePayload(text = "Watch this one https://youtu.be/dQw4w9WgXcQ?si=abc"))
            assertEquals(CaptureOutcome.AlreadySaved(first), again)
            val item = items().single()
            assertTrue(item.savedAt > before.savedAt, "moved to the top")
            assertEquals(120, item.progressSeconds)
            assertEquals("Found title", item.title)
            assertEquals(300, item.durationSeconds)
            assertEquals("Great talk\n\nWatch this one", item.sharedText)
            assertEquals(2, savedEvents(), "another save")
            assertEquals(
                1,
                core.connection.database.noteQueries
                    .count()
                    .executeAsOne(),
            )

            // The same text again isn't repeated.
            core.capture.capture(SharePayload(text = "Great talk https://youtu.be/dQw4w9WgXcQ"))
            assertEquals("Great talk\n\nWatch this one", items().single().sharedText)
        }

    @Test
    fun repeatSharesNeverGrowTheTextPastItsLimit() =
        runTest {
            started()
            repeat(5) { n ->
                core.capture.capture(SharePayload(text = "$n".repeat(4_000) + " https://example.com/a"))
            }
            assertTrue(items().single().sharedText!!.length <= app.metime.core.library.model.Validation.SHARED_TEXT_MAX)
        }

    /** T085 (FR-032): an item marked as deleted never matches; the link is saved as a new item. */
    @Test
    fun aDeletedItemNeverMatches() =
        runTest {
            started()
            val first =
                assertIs<CaptureOutcome.Saved>(
                    core.capture.capture(SharePayload(text = "https://example.com/a")),
                ).itemId
            sql("UPDATE content_item SET deleted_at = 1 WHERE id = ?", first)
            val second =
                assertIs<CaptureOutcome.Saved>(
                    core.capture.capture(SharePayload(text = "https://example.com/a")),
                ).itemId
            assertTrue(first != second)
        }

    /** T108 review: the link worked out when sharing is the one saved, whatever its characters. */
    @Test
    fun theLinkFoundWhenSharingIsTheOneSaved() =
        runTest {
            started()
            val wrapped = "https://www.google.com/url?q=https%3A%2F%2Fexample.com%2Fwhat%27s-new"
            assertIs<CaptureOutcome.Saved>(core.capture.capture(SharePayload(text = wrapped)))
            assertEquals("https://example.com/what's-new", items().single().url)
            assertEquals(0, core.capture.setAsideCount())

            val withAnother =
                "https://l.facebook.com/l.php?u=https%3A%2F%2Fexample.com%2F%22quoted%22" + " also https://b.com"
            assertIs<CaptureOutcome.Saved>(core.capture.capture(SharePayload(text = withAnother)))
            assertTrue(items().none { it.url == "https://b.com" }, "never the other link in the text")
        }

    /** T108 review: a preview picture that can't be stored doesn't stop the share (FR-015a). */
    @Test
    fun aPictureThatCantBeStoredDoesntStopTheShare() =
        runTest {
            val tight =
                TestPlatformServices(
                    root = platform.root,
                    fileSystem =
                        app.metime.core.fakes.FullDiskFileSystem(
                            app.metime.core.fakes.testFileSystem,
                            failInside = ".img",
                        ),
                )
            val core = AppCore(tight.services)
            try {
                assertIs<StartupState.Ready>(core.start())
                val outcome =
                    core.capture.capture(
                        SharePayload(
                            text = "https://example.com/a",
                            preview = SharedPreview(null, "IMG-big".encodeToByteArray()),
                        ),
                    )
                assertIs<CaptureOutcome.Saved>(outcome)
            } finally {
                core.close()
            }
        }
}
