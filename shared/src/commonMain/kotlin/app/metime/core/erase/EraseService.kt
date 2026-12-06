package app.metime.core.erase

import app.metime.core.logging.coreLog
import app.metime.core.platform.CredentialStoreUnavailable
import app.metime.core.platform.PlatformServices

sealed interface EraseResult {
    data object Completed : EraseResult

    data class Failed(
        val reason: String,
    ) : EraseResult
}

/**
 * Erase all data (T097, FR-022, FR-023, research.md R8). Deletes only inside app storage, so files
 * in the user's own folders are never touched. Resumable: an `erase-pending` marker is written
 * first and deleted last, and [finishPending] completes an interrupted erase at the next start.
 */
internal class EraseService(
    private val platform: PlatformServices,
) {
    private val fs = platform.fileSystem
    private val root = platform.locations.root
    private val marker = platform.locations.erasePendingMarker

    /** Call with the library closed and diagnostics stopped. */
    fun eraseAll() {
        fs.createDirectories(root)
        fs.write(marker) { writeUtf8("1") }
        deleteEverything()
    }

    /** Startup step: finishes an erase that was interrupted, before the library opens. */
    fun finishPending() {
        if (fs.exists(marker)) deleteEverything()
    }

    private fun deleteEverything() {
        // The lock file stays: deleting it while held would let the Share Extension lock a new one
        // and save mid-erase (feature 003 re-review L1). It holds nothing.
        fs
            .list(
                root,
            ).filter { it != marker && it.name != LOCK_FILE }
            .forEach { fs.deleteRecursively(it, mustExist = false) }
        // Shows' usernames and passwords (feature 005 research R5). A locked store keeps the marker,
        // so the next start finishes the erase.
        try {
            platform.credentials.removeAll()
        } catch (e: CredentialStoreUnavailable) {
            coreLog.w { "Erase: credentials not removed yet: ${e::class.simpleName}" }
            return
        }
        fs.delete(marker, mustExist = false)
    }

    private companion object {
        const val LOCK_FILE = "library.lock"
    }
}
