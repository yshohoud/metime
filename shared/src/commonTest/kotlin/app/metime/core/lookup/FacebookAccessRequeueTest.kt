package app.metime.core.lookup

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.capture.CaptureOutcome
import app.metime.core.capture.SharePayload
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.fakes.testResource
import app.metime.core.library.model.LookupPurpose
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Facebook items saved before visibility and embedding were recorded are looked up again, once. */
class FacebookAccessRequeueTest {
    private val platform = TestPlatformServices()
    private val core = AppCore(platform.services)

    @AfterTest
    fun tearDown() = core.close()

    /** Saves [link] and finishes its first lookup with [embed] as the player's answer. */
    private suspend fun save(
        link: String,
        embed: String = "<title>Facebook</title>",
    ): String {
        assertIs<StartupState.Ready>(core.start())
        val id = assertIs<CaptureOutcome.Saved>(core.capture.capture(SharePayload(text = link))).itemId
        var request: LookupRequest? = core.lookups.due().firstOrNull { it.itemId == id }
        while (request != null) {
            val body = if (request.step == LookupStep.SOURCE_DETAILS) embed else "<title>Facebook</title>"
            request = core.lookups.complete(request, ok(body, finalUrl = request.url)).next
        }
        return id
    }

    private fun requeue() =
        FacebookAccessRequeue(core.connection) {
            platform.clock.now().toEpochMilliseconds()
        }.runIfNeeded()

    @Test
    fun facebookItemsNotYetKnownAreLookedUpAgainOnce() =
        runTest {
            val unknown = save("https://www.facebook.com/somepage/posts/1")
            val known =
                save(
                    "https://www.facebook.com/somepage/posts/2",
                    embed = testResource("lookup/facebook-embed.html").decodeToString(),
                )
            val other = save("https://example.com/a")
            core.connection.database.libraryMetaQueries
                .setValue(FacebookAccessRequeue.FACEBOOK_ACCESS_DONE_KEY, "")

            assertEquals(1, requeue())
            assertEquals(LookupPurpose.Details, core.lookupsFor(unknown).single().purpose)
            assertTrue(core.lookupsFor(known).isEmpty(), "already known not to be embeddable")
            assertTrue(core.lookupsFor(other).isEmpty(), "only Facebook items")
            assertEquals(0, requeue(), "once")
        }

    @Test
    fun anItemWithALookupWaitingKeepsIt() =
        runTest {
            assertIs<StartupState.Ready>(core.start())
            val id =
                assertIs<CaptureOutcome.Saved>(
                    core.capture.capture(SharePayload(text = "https://www.facebook.com/reel/1000000000000001/")),
                ).itemId
            core.connection.database.libraryMetaQueries
                .setValue(FacebookAccessRequeue.FACEBOOK_ACCESS_DONE_KEY, "")
            assertEquals(0, requeue())
            assertEquals(1, core.lookupsFor(id).size)
        }
}
