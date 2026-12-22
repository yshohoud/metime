package app.metime.core.lookup

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.capture.CaptureOutcome
import app.metime.core.capture.SharePayload
import app.metime.core.fakes.TestPlatformServices
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Facebook posts saved before their own pages were read are looked up again, once. */
class FacebookTitleRequeueTest {
    private val platform = TestPlatformServices()
    private val core = AppCore(platform.services)

    @AfterTest
    fun tearDown() = core.close()

    private suspend fun save(
        link: String,
        subject: String? = null,
        page: String = "<title>Facebook</title>",
    ): String {
        assertIs<StartupState.Ready>(core.start())
        val id =
            assertIs<CaptureOutcome.Saved>(
                core.capture.capture(SharePayload(text = link, subject = subject)),
            ).itemId
        // The lookup of the time found nothing usable and finished.
        var request: LookupRequest? = core.lookups.due().firstOrNull { it.itemId == id }
        while (request !=
            null
        ) {
            request = core.lookups.complete(request, ok(page, finalUrl = request.url)).next
        }
        return id
    }

    private fun requeue() =
        FacebookTitleRequeue(core.connection) {
            platform.clock.now().toEpochMilliseconds()
        }.runIfNeeded()

    @Test
    fun untitledFacebookItemsAreLookedUpAgainOnce() =
        runTest {
            val untitled = save("https://www.facebook.com/groups/a/posts/1")
            val titled = save("https://www.facebook.com/groups/a/posts/2", subject = "Kept as it is")
            val other = save("https://example.com/untitled")
            // A one-time upgrade of rows an older version wrote: run it again by clearing its done-marker.
            core.connection.database.libraryMetaQueries
                .setValue(FacebookTitleRequeue.FACEBOOK_REQUEUE_DONE_KEY, "")
            assertNull(core.lookups.nextDueAt(), "its first lookup finished")

            assertEquals(1, requeue())
            val waiting = core.lookups.due()
            assertTrue(waiting.none { it.itemId == titled }, "an item with a title keeps it")
            assertTrue(waiting.none { it.itemId == other }, "only Facebook items")
            assertEquals(listOf(untitled), waiting.map { it.itemId })
            assertNotEquals(LookupStep.KEEP_PICTURE, waiting.single().step, "its details are looked up again")

            // That lookup runs to its end (nothing found again).
            var request: LookupRequest? = waiting.single()
            while (request != null) {
                request = core.lookups.complete(request, ok("<title>Facebook</title>", finalUrl = request.url)).next
            }
            assertEquals(0, requeue(), "once")
            assertNull(core.lookups.nextDueAt())
        }

    /** Review: a waiting picture download doesn't stop the details being looked up again. */
    @Test
    fun anItemWaitingForItsPictureIsStillLookedUpAgain() =
        runTest {
            // Its first lookup found only a picture, which is still to be downloaded.
            val id =
                save(
                    "https://www.facebook.com/groups/a/posts/3",
                    page = """<title>Facebook</title><meta property="og:image" content="https://cdn.example/p.jpg">""",
                )
            // A one-time upgrade of rows an older version wrote: run it again by clearing its done-marker.
            core.connection.database.libraryMetaQueries
                .setValue(FacebookTitleRequeue.FACEBOOK_REQUEUE_DONE_KEY, "")
            assertEquals(1, requeue())
            val waiting = core.lookups.due()
            assertEquals(setOf(id), waiting.map { it.itemId }.toSet())
            assertEquals(
                setOf(true, false),
                waiting.map { it.step == LookupStep.KEEP_PICTURE }.toSet(),
                "both the picture and the details",
            )
            assertEquals(2, waiting.size)
        }
}
