package app.metime.core.lookup

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.capture.CaptureOutcome
import app.metime.core.capture.SharePayload
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.library.model.EnrichmentStatus
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/**
 * T064 (FR-016): when lookups are retried and when they end, through `details_lookup.attempts`,
 * `next_attempt_at` and `last_outcome` (data-model.md).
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
            val row = core.lookupsFor(id).single()
            assertEquals(1, row.attempts)
            assertEquals(start + 5.minutes.inWholeMilliseconds, row.nextAttemptAt)
            assertTrue(row.lastOutcome.orEmpty().isNotEmpty(), "the outcome is recorded")
            assertEquals(EnrichmentStatus.Pending, core.item(id).enrichmentStatus)
        }

    @Test
    fun aMissingPageEndsAtOnce() =
        runTest {
            for (code in listOf(404, 410)) {
                val id = save("https://example.com/gone-$code")
                core.lookups.complete(core.lookups.due().single(), status(code))
                assertEquals(EnrichmentStatus.Failed, core.item(id).enrichmentStatus, "$code")
                assertTrue(core.lookupsFor(id).isEmpty(), "$code: nothing left to retry")
            }
        }

    @Test
    fun aPageWithNothingUsableEndsDone() =
        runTest {
            val id = save("https://example.com/a")
            core.lookups.complete(core.lookups.due().single(), ok("<html><body></body></html>"))
            assertEquals(EnrichmentStatus.Done, core.item(id).enrichmentStatus)
            assertTrue(core.lookupsFor(id).isEmpty())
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
            assertEquals(EnrichmentStatus.Failed, core.item(id).enrichmentStatus)
            assertTrue(core.lookupsFor(id).isEmpty(), "the row is removed")
            assertTrue(core.lookups.due().isEmpty())
        }
}
