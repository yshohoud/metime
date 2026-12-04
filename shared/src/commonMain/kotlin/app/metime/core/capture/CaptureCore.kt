package app.metime.core.capture

import app.metime.core.feed.TestPictureAddresses
import app.metime.core.library.DefaultLibrarySchema
import app.metime.core.library.LibraryConnection
import app.metime.core.logging.coreLog
import app.metime.core.lookup.DetailsLookupService
import app.metime.core.lookup.FetchResponse
import app.metime.core.lookup.LookupRequest
import app.metime.core.platform.PlatformServices
import app.metime.core.platform.isStorageFailure
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The iOS Share Extension's way into the core (research.md R11, contracts/capture-api.md). It
 * saves into the library only when the library is ready as it is: it never creates, checks,
 * repairs or migrates it, because the extension can be stopped at any moment. Otherwise the share
 * waits in the inbox and the app applies it.
 */
class CaptureCore(
    private val platform: PlatformServices,
    /** Test addresses its lookups keep as they are (debug builds and tests only, invariant 15). */
    private val testAddresses: TestPictureAddresses? = null,
) : AutoCloseable {
    @OptIn(ExperimentalCoroutinesApi::class)
    private val dispatcher = Dispatchers.IO.limitedParallelism(1)

    @kotlin.concurrent.Volatile private var connection: LibraryConnection? = null

    @kotlin.concurrent.Volatile private var opened = false

    /** The library lock, held shared while the library is open here (review M6). */
    @kotlin.concurrent.Volatile private var lease: AutoCloseable? = null

    private val lookups = DetailsLookupService(platform, dispatcher, { openIfReady() }, { testAddresses })

    /** The first lookup request to hand to a background download after a save, if any (research.md R7). */
    @Throws(Exception::class)
    suspend fun backgroundLookupRequest(itemId: String): LookupRequest? =
        withContext(dispatcher) {
            try {
                openIfReady()?.let { lookups.backgroundRequest(it, itemId) }
            } finally {
                release()
            }
        }

    /**
     * The extension's background download finished while the extension was still open (batch 3
     * re-review): the response is kept like any other. A further step isn't run here; it's handed
     * back so the app runs the lookup when it next can, without the attempt counting.
     */
    @Throws(Exception::class)
    suspend fun completeLookup(
        request: LookupRequest,
        response: FetchResponse,
    ) {
        try {
            val next = lookups.complete(request, response).next
            if (next != null) lookups.skippedOffline(next)
        } finally {
            // Lets go of the library again, even when this arrives after closeAndWait (final check).
            releaseAfterSaves()
        }
    }

    /** The extension's background download couldn't connect: the attempt isn't counted (FR-017). */
    @Throws(Exception::class)
    suspend fun skippedOffline(request: LookupRequest) {
        try {
            lookups.skippedOffline(request)
        } finally {
            releaseAfterSaves()
        }
    }

    private val service =
        CaptureService(
            platform,
            dispatcher,
            { openIfReady() },
            lookups,
        )

    @Throws(Exception::class)
    suspend fun capture(
        payload: SharePayload,
        deadlineMillis: Long = CaptureService.DEFAULT_DEADLINE_MILLIS,
    ): CaptureOutcome =
        try {
            service.capture(payload, deadlineMillis)
        } finally {
            // Lets go of the library as soon as the save (even one still applying) is done, so the
            // app never waits on the extension (re-review M3).
            releaser.launch { releaseAfterSaves() }
        }

    private val releaser = CoroutineScope(SupervisorJob() + dispatcher)

    /**
     * Waits for any save still applying, then closes the library and lets go of the lock, on the
     * library thread, so nothing closes them under a running save (batch 3 review M2). The Share
     * Extension calls this before it finishes.
     */
    @Throws(Exception::class)
    suspend fun closeAndWait() = releaseAfterSaves()

    private suspend fun releaseAfterSaves() {
        service.awaitPending()
        withContext(dispatcher) { release() }
    }

    /** Closes the library and lets go of the lock; the next use opens them again. Library thread only. */
    private fun release() {
        val open = connection
        val held = lease
        connection = null
        lease = null
        opened = false
        open?.close()
        held?.close()
    }

    /** Opens the library once, if it exists at this app's schema version; null leaves shares queued. */
    private fun openIfReady(): LibraryConnection? {
        if (opened) return connection
        opened = true
        // The app is opening, repairing or erasing the library, or it's waiting for a repair or erase:
        // leave the share queued for the app, which does those first (T108 review, invariant 1).
        // The markers are checked while holding the lock, so the app can't add one in between.
        val held = platform.libraryLock.tryShared()?.let(::unlessWaiting) ?: return null
        val db = platform.locations.libraryDb
        val driver = if (platform.fileSystem.exists(db)) notReadyAsNull { platform.databaseDrivers.open(db) } else null
        val version = driver?.let { notReadyAsNull { LibraryConnection.schemaVersion(it) } }
        if (driver != null && version != DefaultLibrarySchema.version) {
            driver.close()
            held.close()
            coreLog.i { "The library isn't at this version's schema ($version); share queued for the app" }
            return null
        }
        if (driver == null) {
            held.close()
            return null
        }
        lease = held
        return LibraryConnection(driver).also { connection = it }
    }

    /** [lock], or null (and let go of) when the library is waiting for repair or erase. */
    private fun unlessWaiting(lock: AutoCloseable): AutoCloseable? {
        if (!waitingForRepairOrErase()) return lock
        lock.close()
        return null
    }

    private fun waitingForRepairOrErase(): Boolean {
        val locations = platform.locations
        val markers = listOf(locations.needsRepairMarker, locations.repairPendingMarker, locations.erasePendingMarker)
        return markers.any(platform.fileSystem::exists).also { waiting ->
            if (waiting) coreLog.i { "The library is waiting for repair or erase; share queued for the app" }
        }
    }

    /** Runs [block], treating corruption and storage failures as "not ready" (null); rethrows the rest. */
    @Suppress("TooGenericExceptionCaught") // Only corruption and storage failures are handled.
    private inline fun <T> notReadyAsNull(block: () -> T): T? =
        try {
            block()
        } catch (e: Exception) {
            if (!platform.databaseDrivers.isCorruption(e) && !e.isStorageFailure()) throw e
            coreLog.w { "The extension couldn't open the library (${e::class.simpleName}); share queued" }
            null
        }

    /** For when nothing is running (tests, shutdown); the extension uses [closeAndWait]. */
    override fun close() = release()
}
