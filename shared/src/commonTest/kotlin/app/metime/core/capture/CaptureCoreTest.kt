package app.metime.core.capture

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.fakes.TestSchemaV2
import app.metime.core.fakes.exported
import app.metime.core.fakes.feedItem
import app.metime.core.fakes.feedItems
import app.metime.core.lookup.FetchFailure
import app.metime.core.lookup.FetchResponse
import kotlinx.coroutines.test.runTest
import okio.ByteString
import okio.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * T026, research.md R11: the iOS Share Extension saves through [CaptureCore], which never repairs,
 * migrates or creates the library: whenever the library isn't ready as it is, the share waits in
 * the inbox for the app.
 */
class CaptureCoreTest {
    private val platform = TestPlatformServices()
    private val fs = platform.services.fileSystem
    private val closeables = mutableListOf<AutoCloseable>()

    @AfterTest
    fun tearDown() = closeables.forEach { it.close() }

    private fun hash(path: Path): ByteString = fs.read(path) { readByteString() }.sha256()

    private suspend fun createLibrary(core: AppCore = AppCore(platform.services)) {
        assertIs<StartupState.Ready>(core.start())
        core.close()
    }

    private fun captureCore() = CaptureCore(platform.services).also { closeables += it }

    @Test
    fun anUpToDateLibraryGetsTheItemStraightAway() =
        runTest {
            createLibrary()
            val saved =
                assertIs<CaptureOutcome.Saved>(captureCore().capture(SharePayload(text = "https://a.example/x")))
            val app = AppCore(platform.services).also { closeables += it }
            assertIs<StartupState.Ready>(app.start())
            assertEquals("https://a.example/x", app.exported().item(saved.itemId).url)
        }

    @Test
    fun withNoLibraryYetTheShareWaitsAndTheLibraryIsNotCreated() =
        runTest {
            assertIs<CaptureOutcome.Queued>(captureCore().capture(SharePayload(text = "https://a.example/x")))
            assertTrue(!fs.exists(platform.locations.libraryDb), "only the app creates the library")
            assertEquals(1, CaptureInbox(platform.services).pending().size)
        }

    @Test
    fun aLibraryAtAnotherVersionIsLeftUntouched() =
        runTest {
            createLibrary(AppCore(platform.services, TestSchemaV2()))
            val before = hash(platform.locations.libraryDb)
            assertIs<CaptureOutcome.Queued>(captureCore().capture(SharePayload(text = "https://a.example/x")))
            assertEquals(before, hash(platform.locations.libraryDb))
        }

    @Test
    fun aLibraryThatCantBeOpenedIsLeftUntouched() =
        runTest {
            fs.createDirectories(platform.locations.root)
            fs.write(platform.locations.libraryDb) { write(ByteArray(8_192) { 7 }) }
            val before = hash(platform.locations.libraryDb)
            assertIs<CaptureOutcome.Queued>(captureCore().capture(SharePayload(text = "https://a.example/x")))
            assertEquals(before, hash(platform.locations.libraryDb))
            assertEquals(1, CaptureInbox(platform.services).pending().size)
        }

    @Test
    fun noLinkIsReportedWithoutTouchingAnything() =
        runTest {
            assertIs<CaptureOutcome.NoLink>(captureCore().capture(SharePayload(text = "nothing here")))
            assertTrue(!fs.exists(platform.locations.inboxDir))
        }

    /** T060, research.md R7: the request the extension hands to a background download. */
    @Test
    fun theBackgroundRequestIsTheFirstStepTheSystemCanDownload() =
        runTest {
            createLibrary()
            val core = captureCore()
            val youtube =
                assertIs<CaptureOutcome.Saved>(
                    core.capture(SharePayload(text = "https://youtu.be/dQw4w9WgXcQ")),
                ).itemId
            val request = core.backgroundLookupRequest(youtube)!!
            assertTrue(request.url.startsWith("https://www.youtube.com/oembed?"), request.url)
            val page = assertIs<CaptureOutcome.Saved>(core.capture(SharePayload(text = "https://example.com/a"))).itemId
            assertEquals("https://example.com/a", core.backgroundLookupRequest(page)!!.url)
            // A video or document file can't be capped in a background download: left for the app.
            val file =
                assertIs<CaptureOutcome.Saved>(
                    core.capture(SharePayload(text = "https://example.com/talk.mp4")),
                ).itemId
            assertEquals(null, core.backgroundLookupRequest(file))
        }

    /**
     * Debug builds' test addresses (the UI tests' local http server) are kept as they are in the
     * extension's background request too, as in the app's lookups; anything else is upgraded to https.
     */
    @Test
    fun theBackgroundRequestKeepsAllowedTestAddresses() =
        runTest {
            createLibrary()
            val local = "http://127.0.0.1:8080/article/a"
            val core =
                CaptureCore(platform.services, testAddresses = { it.startsWith("http://127.0.0.1:") })
                    .also { closeables += it }
            val id = assertIs<CaptureOutcome.Saved>(core.capture(SharePayload(text = local))).itemId
            assertEquals(local, core.backgroundLookupRequest(id)!!.url)
            val other = assertIs<CaptureOutcome.Saved>(core.capture(SharePayload(text = "http://example.com/b"))).itemId
            assertEquals("https://example.com/b", core.backgroundLookupRequest(other)!!.url)
        }

    /**
     * Batch 3 review M4: the extension's background request is leased, so the app doesn't make the
     * same request again while it runs, and a late answer to it doesn't undo later attempts.
     */
    @Test
    fun theBackgroundRequestIsLeasedAndALateAnswerIsIgnored() =
        runTest {
            createLibrary()
            val share = captureCore()
            val id = assertIs<CaptureOutcome.Saved>(share.capture(SharePayload(text = "https://example.com/a"))).itemId
            val background = share.backgroundLookupRequest(id)!!
            assertEquals(1, background.attempt)
            assertEquals(null, share.backgroundLookupRequest(id), "handed out once")

            val app = AppCore(platform.services).also { closeables += it }
            assertIs<StartupState.Ready>(app.start())
            assertTrue(app.lookups.due().isEmpty(), "leased by the background download")
            platform.clock.advance(kotlin.time.Duration.parse("3m"))
            val second = app.lookups.due().single()
            assertEquals(2, second.attempt)
            app.lookups.complete(background, FetchResponse.Failure(FetchFailure.NETWORK))
            // Attempt 2 still holds its lease, and when that runs out the next one is attempt 3: had the
            // late answer counted, the lookup would be waiting out a retry delay as attempt 2.
            assertTrue(app.lookups.due().isEmpty(), "the late answer to attempt 1 changed nothing")
            platform.clock.advance(kotlin.time.Duration.parse("10m"))
            assertEquals(
                3,
                app.lookups
                    .due()
                    .single()
                    .attempt,
                "the late answer to attempt 1 changed nothing",
            )
        }

    /** Batch 3 re-review: a background answer the extension receives itself is kept, and frees the lease. */
    @Test
    fun theExtensionCompletesItsOwnBackgroundLookup() =
        runTest {
            createLibrary()
            val share = captureCore()
            val id = assertIs<CaptureOutcome.Saved>(share.capture(SharePayload(text = "https://example.com/a"))).itemId
            val request = share.backgroundLookupRequest(id)!!
            val page = "<html><head><title>Why Slow Mornings Matter</title></head></html>".encodeToByteArray()
            share.completeLookup(request, FetchResponse.Body(request.url, 200, "text/html", page, false))
            share.closeAndWait()
            val app = AppCore(platform.services).also { closeables += it }
            assertIs<StartupState.Ready>(app.start())
            assertEquals("Why Slow Mornings Matter", app.feedItem(id).title)
        }

    /** Batch 3 final check: a late lookup answer after closing doesn't leave the library held. */
    @Test
    fun aLateLookupAnswerLetsGoOfTheLibrary() =
        runTest {
            createLibrary()
            val share = captureCore()
            val id = assertIs<CaptureOutcome.Saved>(share.capture(SharePayload(text = "https://example.com/a"))).itemId
            val request = share.backgroundLookupRequest(id)!!
            share.closeAndWait()
            assertEquals(0, platform.libraryLock.sharedHolds)
            share.completeLookup(request, FetchResponse.Failure(FetchFailure.TIMEOUT))
            assertEquals(0, platform.libraryLock.sharedHolds, "let go after the late answer")
            share.skippedOffline(request)
            assertEquals(0, platform.libraryLock.sharedHolds, "and after a hand-back")
        }

    /** Batch 3 re-review: a background download that couldn't connect doesn't use up the attempt. */
    @Test
    fun anOfflineBackgroundLookupIsHandedBack() =
        runTest {
            createLibrary()
            val share = captureCore()
            val id = assertIs<CaptureOutcome.Saved>(share.capture(SharePayload(text = "https://example.com/a"))).itemId
            share.skippedOffline(share.backgroundLookupRequest(id)!!)
            share.closeAndWait()
            val app = AppCore(platform.services).also { closeables += it }
            assertIs<StartupState.Ready>(app.start())
            assertEquals(
                1,
                app.lookups
                    .due()
                    .single()
                    .attempt,
                "due again at once, as the first attempt",
            )
        }

    /** Batch 3 review M2: closing waits for a save still applying, which then lands in the library. */
    @Test
    fun closingWaitsForASaveStillApplying() =
        runTest {
            createLibrary()
            val share = CaptureCore(platform.services)
            val outcome = share.capture(SharePayload(text = "https://example.com/slow"), deadlineMillis = 0)
            share.closeAndWait()
            assertTrue(
                CaptureInbox(platform.services).pending().isEmpty(),
                "applied before the library was let go ($outcome)",
            )
            val app = AppCore(platform.services).also { closeables += it }
            assertIs<StartupState.Ready>(app.start())
            assertEquals(1, app.feedItems().size)
        }

    /** Review M6: while the app has the library locked (opening, repairing, erasing), shares wait. */
    @Test
    fun whileTheAppHoldsTheLibraryTheShareWaits() =
        runTest {
            createLibrary()
            val before = hash(platform.locations.libraryDb)
            platform.libraryLock.heldExclusively = true
            assertIs<CaptureOutcome.Queued>(captureCore().capture(SharePayload(text = "https://a.example/x")))
            assertEquals(before, hash(platform.locations.libraryDb))
            assertEquals(1, CaptureInbox(platform.services).pending().size)
        }
}
