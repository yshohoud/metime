package app.metime.android.lookup

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/**
 * Starts details lookups in the background (research.md R7): straight after a share and at app
 * start ("now"), and at the next retry time ("later"). Work waits for a connection (FR-017).
 */
object LookupScheduler {
    private const val NOW = "details-lookup-now"
    private const val LATER = "details-lookup-later"

    private val connected = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    /**
     * Runs due lookups as soon as there's a connection. After a share the run is appended to one
     * already going, so a share saved after that run last looked still gets its own run (with `KEEP`
     * it was dropped). Otherwise (opening the app) a waiting run is kept, so days offline with many
     * opens don't queue a chain of runs (batch 6 review).
     */
    fun now(
        context: Context,
        afterShare: Boolean = false,
    ) {
        val work = OneTimeWorkRequestBuilder<DetailsLookupWorker>().setConstraints(connected).build()
        val policy = if (afterShare) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.KEEP
        WorkManager.getInstance(context).enqueueUniqueWork(NOW, policy, work)
    }

    /** Runs lookups again at [atMillis] (the next retry), replacing any earlier plan. */
    fun at(
        context: Context,
        atMillis: Long,
        nowMillis: Long,
    ) {
        val work =
            OneTimeWorkRequestBuilder<DetailsLookupWorker>()
                .setConstraints(connected)
                .setInitialDelay((atMillis - nowMillis).coerceAtLeast(0), TimeUnit.MILLISECONDS)
                .build()
        WorkManager.getInstance(context).enqueueUniqueWork(LATER, ExistingWorkPolicy.REPLACE, work)
    }
}
