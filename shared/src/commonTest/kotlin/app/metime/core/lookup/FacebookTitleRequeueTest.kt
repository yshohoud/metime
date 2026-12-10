package app.metime.core.lookup

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.capture.CaptureOutcome
import app.metime.core.capture.SharePayload
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.library.model.LookupPurpose
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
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
            request = core.lookups.complete(request, ok("<title>Facebook</title>", finalUrl = request.url)).next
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
            core.connection.database.libraryMetaQueries
                .setValue(FacebookTitleRequeue.FACEBOOK_REQUEUE_DONE_KEY, "")
            assertTrue(core.lookupsFor(untitled).isEmpty(), "its first lookup finished")

            assertEquals(1, requeue())
            assertEquals(LookupPurpose.Details, core.lookupsFor(untitled).single().purpose)
            assertTrue(core.lookupsFor(titled).isEmpty(), "an item with a title keeps it")
            assertTrue(core.lookupsFor(other).isEmpty(), "only Facebook items")

            core.connection.database.detailsLookupQueries
                .removeForItem(untitled)
            assertEquals(0, requeue(), "once")
            assertTrue(core.lookupsFor(untitled).isEmpty())
        }

    /** Review: a waiting picture download doesn't stop the details being looked up again. */
    @Test
    fun anItemWaitingForItsPictureIsStillLookedUpAgain() =
        runTest {
            val id = save("https://www.facebook.com/groups/a/posts/3")
            LookupStore(platform.services, core.connection).queueKeepPicture(id)
            core.connection.database.libraryMetaQueries
                .setValue(FacebookTitleRequeue.FACEBOOK_REQUEUE_DONE_KEY, "")
            assertEquals(1, requeue())
            assertEquals(
                setOf(LookupPurpose.KeepPicture, LookupPurpose.Details),
                core.lookupsFor(id).map { it.purpose }.toSet(),
            )
        }
}
