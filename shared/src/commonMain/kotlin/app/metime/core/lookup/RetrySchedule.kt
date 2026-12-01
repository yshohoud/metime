package app.metime.core.lookup

import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/** When a failed lookup is tried again (FR-016, research.md R6): 6 attempts with growing waits. */
object RetrySchedule {
    const val MAX_ATTEMPTS = 6

    private val waits: List<Duration> = listOf(5.minutes, 30.minutes, 2.hours, 12.hours, 24.hours)

    /** When to try again after [attempts] failed attempts, or null when there are no more tries. */
    fun nextAttemptAt(
        attempts: Int,
        now: Long,
    ): Long? = waits.getOrNull(attempts - 1)?.let { now + it.inWholeMilliseconds }?.takeIf { attempts < MAX_ATTEMPTS }
}
