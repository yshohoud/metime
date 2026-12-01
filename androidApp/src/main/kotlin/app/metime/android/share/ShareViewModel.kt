package app.metime.android.share

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.metime.core.capture.CaptureOutcome
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async

/**
 * One share's save and confirmation, kept across [ShareActivity] being recreated (rotation, theme,
 * font or fold changes), so the save isn't cancelled or repeated and the confirmation shows once.
 */
class ShareViewModel : ViewModel() {
    private var save: Deferred<CaptureOutcome>? = null
    private var confirmed = false
    private var problemShownAt: Long? = null

    /** Starts the save the first time only; reading the shared content runs off the main thread. */
    fun start(block: suspend () -> CaptureOutcome) {
        if (save == null) save = viewModelScope.async(Dispatchers.IO) { block() }
    }

    suspend fun outcome(): CaptureOutcome = checkNotNull(save) { "start() first" }.await()

    /** True the first time only: the Toast isn't shown again after a recreation. */
    fun markConfirmed(): Boolean = !confirmed.also { confirmed = true }

    /** The problem card's time left, starting the clock the first time it's shown. */
    fun remainingProblemMillis(full: Long): Long {
        val now = SystemClock.elapsedRealtime()
        val shownAt = problemShownAt ?: now.also { problemShownAt = it }
        return (full - (now - shownAt)).coerceAtLeast(0)
    }
}
