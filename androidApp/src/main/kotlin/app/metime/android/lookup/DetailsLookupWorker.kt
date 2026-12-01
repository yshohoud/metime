package app.metime.android.lookup

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.metime.android.BuildConfig
import app.metime.android.BuildVariantHooks
import app.metime.android.MeTimeApplication
import app.metime.android.share.drainShares
import app.metime.core.lookup.DetailsLookupService
import app.metime.core.lookup.LookupRequest
import app.metime.core.lookup.LookupStep
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Runs the due details lookups (research.md R7): each lookup's steps in order through
 * [OkHttpDetailsFetcher], then plans the next run for the next retry. Logs counts and types only
 * (FR-021).
 */
class DetailsLookupWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result =
        running.withLock {
            val app = applicationContext as MeTimeApplication
            val session = app.session.value
            session.awaitStarted()
            if (!session.core.isLibraryOpen) return@withLock Result.retry()
            // Shares still waiting in the inbox are applied first, so their lookups run too (review M6).
            session.core.drainShares()
            val lookups = session.core.lookups
            val ran = runDue(lookups, fetcher(app))
            Log.i(TAG, "Details lookups run: $ran")
            lookups.nextDueAt()?.let { LookupScheduler.at(applicationContext, it, session.core.nowMillis()) }
            Result.success()
        }

    private suspend fun runDue(
        lookups: DetailsLookupService,
        fetcher: OkHttpDetailsFetcher,
    ): Int {
        var ran = 0
        val seen = mutableSetOf<String>()
        while (!isStopped) {
            // A lookup still due after running (the library closed meanwhile) waits for the next run.
            val due = lookups.due().filter { seen.add("${it.itemId}/${it.step}") }
            if (due.isEmpty()) break
            for ((index, first) in due.withIndex()) {
                if (!runChain(lookups, fetcher, first, due.drop(index + 1))) return ran
                ran++
            }
        }
        return ran
    }

    /**
     * Runs one lookup's steps. Returns false when the worker was stopped (the connection went, or
     * the system needs the time back): the step in flight and [rest] of the batch are handed back,
     * so none loses an attempt (batch 3 re-review H1).
     */
    private suspend fun runChain(
        lookups: DetailsLookupService,
        fetcher: OkHttpDetailsFetcher,
        first: LookupRequest,
        rest: List<LookupRequest>,
    ): Boolean {
        var request = first.takeIf { it.step != LookupStep.SYSTEM_LINK_PREVIEW }
        try {
            while (request != null && !isStopped) {
                request = lookups.complete(request, fetcher.fetch(request)).next
            }
        } finally {
            if (isStopped) {
                withContext(NonCancellable) { (listOfNotNull(request) + rest).forEach { lookups.skippedOffline(it) } }
            }
        }
        return !isStopped
    }

    private companion object {
        const val TAG = "MeTime"

        /** One run at a time in this process, so a lookup is never fetched twice at once. */
        val running = Mutex()

        private var shared: OkHttpDetailsFetcher? = null

        @Suppress("UnusedParameter") // Keeps one fetcher (and its connection pool) per process.
        fun fetcher(app: MeTimeApplication): OkHttpDetailsFetcher =
            shared ?: OkHttpDetailsFetcher(BuildConfig.VERSION_NAME, BuildVariantHooks.LOOKUP_ALLOWS_LOCAL_ADDRESSES)
                .also { shared = it }
    }
}
