package app.metime.core.lookup

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.capture.CaptureOutcome
import app.metime.core.capture.SharePayload
import app.metime.core.fakes.LibraryFixtures
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.fakes.feedItem
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T030: every item's picture is kept with it, once (FR-015a, FR-015b, Constitution III). */
class KeptPicturesTest {
    private val platform = TestPlatformServices()
    private val fs = platform.services.fileSystem
    private val core = AppCore(platform.services)

    @AfterTest
    fun tearDown() = core.close()

    private fun kept(id: String) = platform.locations.picturesDir / "$id.jpg"

    private suspend fun savedWithPicture(): Pair<String, LookupRequest> {
        assertIs<StartupState.Ready>(core.start())
        val id =
            assertIs<CaptureOutcome.Saved>(
                core.capture.capture(SharePayload(text = "https://example.com/a")),
            ).itemId
        val details = core.lookups.due().single()
        core.lookups.complete(
            details,
            ok("""<title>T</title><meta property="og:image" content="https://cdn.example/p.jpg">"""),
        )
        return id to core.lookups.due().single()
    }

    @Test
    fun thePictureIsKeptAsACardSizedJpeg() =
        runTest {
            val (id, request) = savedWithPicture()
            assertEquals(LookupStep.KEEP_PICTURE, request.step)
            core.lookups.complete(
                request,
                FetchResponse.Body(request.url, 200, "image/png", "IMG-bytes".encodeToByteArray(), false),
            )
            assertEquals("JPEG:IMG-bytes", fs.read(kept(id)) { readUtf8() })
            assertEquals(listOf(1_280), platform.pictures.calls)
            assertTrue("\"picture_kept\":true" in core.details(id))
            assertNotNull(core.feedItem(id).keptPicturePath, "the Library card shows the kept picture")
            assertNull(core.lookups.nextDueAt(), "nothing left to fetch")
            assertTrue(core.lookups.due().isEmpty())
        }

    @Test
    fun aPictureThatCantBeDecodedIsRetried() =
        runTest {
            val (id, request) = savedWithPicture()
            core.lookups.complete(
                request,
                FetchResponse.Body(request.url, 200, "image/png", "garbage".encodeToByteArray(), false),
            )
            assertFalse(fs.exists(kept(id)))
            val retry = core.waitingLookups(platform.clock).single()
            assertEquals(LookupStep.KEEP_PICTURE, retry.step, "tried again later")
            assertEquals(2, retry.attempt, "the unusable picture counted as an attempt")
        }

    @Test
    fun aKeptPictureIsNeverReplaced() =
        runTest {
            val (id, request) = savedWithPicture()
            core.lookups.complete(
                request,
                FetchResponse.Body(request.url, 200, "image/png", "IMG-first".encodeToByteArray(), false),
            )
            core.lookups.keepShownPicture(id, "IMG-second".encodeToByteArray())
            assertEquals("JPEG:IMG-first", fs.read(kept(id)) { readUtf8() })
        }

    @Test
    fun olderItemsKeepTheirPictureWhenShownAndAreNeverFetchedInBulk() =
        runTest {
            assertIs<StartupState.Ready>(core.start())
            val older = LibraryFixtures.populate(core, platform.clock, items = 20).first()
            assertTrue(core.lookups.due().isEmpty(), "no requests for items nobody looks at")
            core.lookups.keepShownPicture(older, "IMG-shown".encodeToByteArray())
            assertEquals("JPEG:IMG-shown", fs.read(kept(older)) { readUtf8() })
            assertTrue("\"picture_kept\":true" in core.details(older))
            assertNull(core.lookups.nextDueAt(), "nothing queued for it")
        }

    @Test
    fun aMissingKeptPictureIsKeptAgainWhenShown() =
        runTest {
            val (id, request) = savedWithPicture()
            core.lookups.complete(
                request,
                FetchResponse.Body(request.url, 200, "image/png", "IMG-first".encodeToByteArray(), false),
            )
            fs.delete(kept(id)) // as after an Android cloud restore
            core.lookups.keepShownPicture(id, "IMG-again".encodeToByteArray())
            assertEquals("JPEG:IMG-again", fs.read(kept(id)) { readUtf8() })
        }
}
