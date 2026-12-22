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
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration

/** T065 (FR-005, FR-017): saving needs no connection, and being offline never uses up an attempt. */
class OfflineLookupTest {
    private val platform = TestPlatformServices()
    private val core = AppCore(platform.services)

    @AfterTest
    fun tearDown() = core.close()

    @Test
    fun offlineTheShareIsSavedAndItsLookupWaitsWithoutLosingAttempts() =
        runTest {
            assertIs<StartupState.Ready>(core.start())
            // Capture never touches the network (FR-005): saved, within the deadline.
            val saved =
                assertIs<CaptureOutcome.Saved>(core.capture.capture(SharePayload(text = "https://example.com/a")))
            // A day of wake-ups with no connection.
            repeat(24) {
                core.lookups.due().forEach { core.lookups.skippedOffline(it) }
                platform.clock.advance(Duration.parse("1h"))
            }

            // The connection returns: the lookup, still waiting, runs as its first attempt and finds the details.
            val request = core.lookups.due().single()
            assertEquals(saved.itemId, request.itemId)
            assertNotEquals(LookupStep.KEEP_PICTURE, request.step)
            assertEquals(1, request.attempt, "no attempt was used up offline")
            core.lookups.complete(request, ok("<title>Why Slow Mornings Matter</title>"))
            assertEquals("Why Slow Mornings Matter", core.item(saved.itemId).title)
            assertNull(core.lookups.nextDueAt(), "the lookup is done")
            assertFalse(core.detailsStillPending(saved.itemId), "done, not pending")
        }

    @Test
    fun aStepHandedBackMidLookupIsDueAgainAtOnce() =
        runTest {
            assertIs<StartupState.Ready>(core.start())
            val saved =
                assertIs<CaptureOutcome.Saved>(
                    core.capture.capture(SharePayload(text = "https://youtu.be/dQw4w9WgXcQ")),
                )
            val first = core.lookups.due().single()
            assertEquals(saved.itemId, first.itemId)
            core.lookups.skippedOffline(first)
            val again = core.lookups.due().single()
            assertEquals(first.url, again.url)
            assertEquals(1, again.attempt, "the handed-back step didn't use up an attempt")
            assertTrue(core.lookups.due().isEmpty(), "leased again by the second due()")
        }
}
