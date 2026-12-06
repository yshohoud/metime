package app.metime.android.shows

import android.content.Context
import android.database.sqlite.SQLiteException
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import app.metime.core.shows.FeedChecks
import app.metime.core.shows.FeedFetch
import app.metime.core.shows.FeedResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Drives the core's feed checks while MeTime is on screen (contracts/shows-api.md `FeedChecks`,
 * research R11): up to four loops of next → fetch → complete. Offline, a request isn't made and the
 * core is told so, which changes nothing it knows. Never runs in the background (the shell starts
 * it when MeTime is shown and stops it when it isn't).
 */
class FeedCheckRunner(
    private val checks: FeedChecks,
    private val fetch: suspend (FeedFetch) -> FeedResponse,
    private val isOnline: () -> Boolean,
) {
    private var scope: CoroutineScope? = null

    fun start() {
        if (scope != null) return
        scope =
            CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scope ->
                repeat(LOOPS) { scope.launch { loop() } }
            }
    }

    fun stop() {
        scope?.cancel()
        scope = null
    }

    private suspend fun CoroutineScope.loop() {
        while (isActive) {
            try {
                val first = checks.next() ?: return
                check(first)
            } catch (e: CancellationException) {
                throw e // The runner stopped: not a failure (JobCancellationException is an IllegalStateException).
            } catch (e: SQLiteException) {
                pauseAfter(e)
            } catch (e: IOException) {
                pauseAfter(e)
            } catch (e: IllegalStateException) {
                // The library closed under the loop (a restart or an erase).
                pauseAfter(e)
            }
        }
    }

    /** One check: its request, then its follow-up (its one sign-in retry, research R5) at once. */
    private suspend fun check(first: FeedFetch) {
        var next: FeedFetch? = first
        while (next != null) {
            val response =
                try {
                    if (isOnline()) fetch(next) else FeedResponse.Offline
                } catch (e: CancellationException) {
                    // Stopped mid-fetch (MeTime left the screen): the core is still told, or the
                    // show stays "in flight" and is never checked again, and an add never hears back.
                    withContext(NonCancellable) { checks.complete(next, FeedResponse.Offline) }
                    throw e
                }
            val outcome = checks.complete(next, response)
            Log.i(TAG, "feed check: ${outcome.outcome.raw}")
            next = outcome.next
        }
    }

    /** Logged by type only; the loop waits a moment so a persistent failure can't spin (Constitution XI, X). */
    private suspend fun pauseAfter(error: Exception) {
        Log.w(TAG, "Feed check failed: ${error::class.simpleName}")
        delay(RETRY_MILLIS)
    }

    companion object {
        const val LOOPS = 4
        private const val RETRY_MILLIS = 2_000L
        private const val TAG = "MeTime"

        /** Whether the device has a network that reaches the internet. */
        fun online(context: Context): () -> Boolean {
            val connectivity = context.getSystemService(ConnectivityManager::class.java)
            return {
                val network = connectivity?.activeNetwork
                connectivity
                    ?.getNetworkCapabilities(
                        network,
                    )?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ==
                    true
            }
        }
    }
}

/** The show screen to show over the Library, and whether it opens with its sign-in (US2 review). */
data class ShowRoute(
    val itemId: String,
    val signIn: Boolean = false,
)

/** "Add podcast or blog", optionally with an address to read at once ("Follow blog or podcast", scenario 5.3). */
data class AddShowRequest(
    val address: String? = null,
)
