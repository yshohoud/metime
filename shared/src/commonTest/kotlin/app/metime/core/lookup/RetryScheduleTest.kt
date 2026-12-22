package app.metime.core.lookup

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.capture.CaptureOutcome
import app.metime.core.capture.SharePayload
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.fakes.feedItemOrNull
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * T064 (FR-016): when lookups are retried and when they end, as the app hands them out
 * (`details_lookup.attempts` and `next_attempt_at`, data-model.md).
 */
class RetryScheduleTest {
    private val platform = TestPlatformServices()
    private val core = AppCore(platform.services)

    @AfterTest
    fun tearDown() = core.close()

    private suspend fun save(link: String): String {
        assertIs<StartupState.Ready>(core.start())
        return assertIs<CaptureOutcome.Saved>(core.capture.capture(SharePayload(text = link))).itemId
    }

    @Test
    fun retriesComeAt5And30MinutesThen2And12And24Hours() {
        val now = 1_000_000L
        val waits = listOf(5.minutes, 30.minutes, 2.hours, 12.hours, 24.hours)
        waits.forEachIndexed { index, wait ->
            assertEquals(
                now + wait.inWholeMilliseconds,
                RetrySchedule.nextAttemptAt(index + 1, now),
                "after ${index + 1}",
            )
        }
        assertNull(RetrySchedule.nextAttemptAt(RetrySchedule.MAX_ATTEMPTS, now), "no seventh attempt")
    }

    @Test
    fun aServerFailureIsRetriedOnSchedule() =
        runTest {
            val id = save("https://example.com/a")
            val start = core.nowMillis()
            core.lookups.complete(core.lookups.due().single(), status(503))
            assertEquals(start + 5.minutes.inWholeMilliseconds, core.lookups.nextDueAt())
            assertTrue(core.lookups.due().isEmpty(), "not before then")
            platform.clock.current = Instant.fromEpochMilliseconds(start + 5.minutes.inWholeMilliseconds)
            val retry = core.lookups.due().single()
            assertEquals(id, retry.itemId)
            assertNotEquals(LookupStep.KEEP_PICTURE, retry.step, "its details are still to find")
            assertEquals(2, retry.attempt, "the failure counted as the first attempt")
        }

    @Test
    fun aMissingPageEndsAtOnce() =
        runTest {
            for (code in listOf(404, 410)) {
                val id = save("https://example.com/gone-$code")
                core.lookups.complete(core.lookups.due().single(), status(code))
                assertEquals(
                    emptyList(),
                    core.waitingLookups(platform.clock).detailsFor(id),
                    "$code: nothing left to retry",
                )
                assertNotNull(core.feedItemOrNull(id), "$code: the item stays saved")
                assertFalse(core.detailsStillPending(id), "$code: ended, not pending")
            }
        }

    @Test
    fun aPageWithNothingUsableEndsTheLookup() =
        runTest {
            val id = save("https://example.com/a")
            core.lookups.complete(core.lookups.due().single(), ok("<html><body></body></html>"))
            assertNull(core.lookups.nextDueAt(), "the lookup ended")
            assertNotNull(core.feedItemOrNull(id))
            assertFalse(core.detailsStillPending(id), "ended, not pending")
        }

    @Test
    fun theSixthFailureEndsTheLookup() =
        runTest {
            val id = save("https://example.com/a")
            repeat(RetrySchedule.MAX_ATTEMPTS) { attempt ->
                val request = core.lookups.due().single()
                assertEquals(attempt + 1, request.attempt)
                core.lookups.complete(request, FetchResponse.Failure(FetchFailure.TIMEOUT))
                platform.clock.advance(Duration.parse("25h"))
            }
            assertNull(core.lookups.nextDueAt(), "nothing left to retry")
            assertTrue(core.lookups.due().isEmpty())
            assertNotNull(core.feedItemOrNull(id), "the item stays saved")
            assertFalse(core.detailsStillPending(id), "given up, not left pending")
        }
}
