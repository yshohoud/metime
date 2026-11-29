package app.metime.core.storage

import app.metime.core.logging.coreLog
import app.metime.core.platform.PlatformServices
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import okio.FileNotFoundException
import okio.Path

data class StorageUsage(
    val totalBytes: Long,
    val isFinal: Boolean,
)

/**
 * How much space MeTime uses (T079, FR-016 Storage, research.md R12): everything under the app's
 * own storage folder (the library with its -wal and -shm files, backups, quarantine, caches,
 * downloads and diagnostics). Nothing outside it is counted, and symbolic links aren't followed.
 */
class StorageUsageService(
    private val platform: PlatformServices,
) {
    /** Emits a running total after each top-level folder, then the final total. Runs off the main thread. */
    fun usage(): Flow<StorageUsage> =
        flow {
            val fs = platform.fileSystem
            val root = platform.locations.root
            var total = 0L
            val children = if (fs.exists(root)) fs.list(root).sorted() else emptyList()
            for (child in children) {
                total += sizeOf(child)
                emit(StorageUsage(total, isFinal = false))
            }
            emit(StorageUsage(total, isFinal = true))
        }.flowOn(Dispatchers.IO)

    private fun sizeOf(path: Path): Long {
        val fs = platform.fileSystem
        val metadata =
            try {
                fs.metadata(path)
            } catch (e: FileNotFoundException) {
                // Deleted while counting (for example a cache file): it no longer uses space.
                coreLog.d { "A file went away while counting storage: ${e::class.simpleName}" }
                return 0
            }
        return when {
            metadata.symlinkTarget != null -> 0
            metadata.isDirectory -> fs.list(path).sumOf(::sizeOf)
            else -> metadata.size ?: 0
        }
    }
}
