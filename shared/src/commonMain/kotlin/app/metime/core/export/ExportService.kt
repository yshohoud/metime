package app.metime.core.export

import app.metime.core.StartupState
import app.metime.core.library.LibraryConnection
import app.metime.core.logging.coreLog
import app.metime.core.platform.PlatformServices
import app.metime.core.platform.isStorageFailure
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.json.JsonObject
import okio.BufferedSink
import okio.IOException
import okio.Path
import okio.buffer
import okio.use
import kotlin.coroutines.CoroutineContext

/**
 * Exports the whole library to one JSON file (T096, FR-020, FR-021, research.md R7). The file is
 * written to a temporary name, flushed and renamed; only then is [ExportProgress.Completed]
 * emitted. Cancelling collection deletes the temporary file. Every failure is reported as
 * [ExportProgress.Failed], never thrown (T142).
 */
class ExportService internal constructor(
    private val platform: PlatformServices,
    private val libraryContext: CoroutineContext,
    private val connection: () -> LibraryConnection?,
    private val startupState: () -> StartupState?,
) {
    private val fs = platform.fileSystem
    private val dir = platform.locations.exportsTmpDir

    /** Exports the open library. */
    fun export(): Flow<ExportProgress> =
        flow {
            val open = connection()
            if (open == null) {
                emit(ExportProgress.Failed(ExportFailure.LIBRARY_UNREADABLE))
                return@flow
            }
            val failure =
                unreadableIfCorrupt {
                    val source = DatabaseSource(open.database, LibraryConnection.schemaVersion(open.driver))
                    write(source, salvage = false, neededBytes = librarySize() * SPACE_FACTOR + SPACE_MARGIN)
                }
            failure?.let { emit(it) }
        }.flowOn(libraryContext)

    /**
     * "Export what can be read" (FR-010): after [StartupState.MigrationFailed], from the untouched
     * library (or its backup if it's gone); after [StartupState.LibraryRecovered], from the
     * quarantined copy. Neither file is ever modified: a working copy is read instead (T146).
     */
    fun salvageExport(): Flow<ExportProgress> =
        flow {
            val original = salvageSourceFile()
            if (original == null) {
                emit(ExportProgress.Failed(ExportFailure.LIBRARY_UNREADABLE))
                return@flow
            }
            val originalSize = platform.locations.databaseFiles(original).sumOf(::sizeOf)
            // Room for the working copy and the export, checked before copying anything.
            if (freeBytes() < originalSize * (1 + SPACE_FACTOR) + SPACE_MARGIN) {
                emit(ExportProgress.Failed(ExportFailure.NOT_ENOUGH_SPACE))
                return@flow
            }
            val copy = workingCopyPath()
            try {
                try {
                    copyFiles(original, copy)
                } catch (e: IOException) {
                    coreLog.w { "Salvage copy failed: ${e::class.simpleName}" }
                    emit(ExportProgress.Failed(failureFor(e)))
                    return@flow
                }
                val failure = unreadableIfCorrupt { writeSalvage(copy) }
                failure?.let { emit(it) }
            } finally {
                platform.locations.databaseFiles(copy).forEach { fs.delete(it, mustExist = false) }
            }
        }.flowOn(libraryContext)

    private suspend fun FlowCollector<ExportProgress>.writeSalvage(copy: Path) {
        val drivers = platform.databaseDrivers
        val driver = drivers.open(copy, foreignKeys = false)
        try {
            val source = SalvageSource(driver, drivers::isCorruption, platform.clock)
            if (source.nothingReadable) {
                emit(ExportProgress.Failed(ExportFailure.LIBRARY_UNREADABLE))
            } else {
                write(source, salvage = true, neededBytes = sizeOf(copy) * SPACE_FACTOR + SPACE_MARGIN)
            }
        } finally {
            driver.close()
        }
    }

    /** Removes temporary files left by an export that was interrupted (startup step). */
    internal fun removeLeftovers() {
        try {
            if (!fs.exists(dir)) return
            fs.list(dir).filter { it.name.endsWith(TMP) }.forEach { fs.delete(it, mustExist = false) }
        } catch (e: IOException) {
            // Only cache space is at stake; the next start tries again.
            coreLog.w { "Couldn't remove leftover exports: ${e::class.simpleName}" }
        }
    }

    /**
     * Runs [block], turning damage the driver reports into [ExportFailure.LIBRARY_UNREADABLE].
     * Anything that isn't damage is rethrown (Constitution XI).
     */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun unreadableIfCorrupt(block: suspend () -> Unit): ExportProgress.Failed? =
        try {
            block()
            null
        } catch (e: RuntimeException) {
            if (!platform.databaseDrivers.isCorruption(e)) throw e
            coreLog.w { "Export stopped: the library couldn't be read (${e::class.simpleName})" }
            ExportProgress.Failed(ExportFailure.LIBRARY_UNREADABLE)
        }

    private suspend fun FlowCollector<ExportProgress>.write(
        source: ExportSource,
        salvage: Boolean,
        neededBytes: Long,
    ) {
        val date =
            platform.clock
                .now()
                .toString()
                .take(DATE_LENGTH)
        val final = dir / "MeTime-Export-$date.json"
        val tmp = dir / (final.name + TMP)
        var moved = false
        try {
            fs.createDirectories(dir)
            // Earlier exports in the cache have been shared already; they don't count against the space.
            fs.list(dir).forEach { fs.delete(it, mustExist = false) }
            if (freeBytes() < neededBytes) {
                emit(ExportProgress.Failed(ExportFailure.NOT_ENOUGH_SPACE))
                return
            }
            fs.sink(tmp).buffer().use { sink -> ExportWriter(sink, source, salvage).writeAll { emit(it) } }
            fs.atomicMove(tmp, final)
            moved = true
            emit(ExportProgress.Completed(final.toString(), source.itemCount, source.skipped))
        } catch (e: IOException) {
            coreLog.w { "Export failed: ${e::class.simpleName}" }
            emit(ExportProgress.Failed(failureFor(e)))
        } finally {
            if (!moved) fs.delete(tmp, mustExist = false)
        }
    }

    private inner class ExportWriter(
        private val sink: BufferedSink,
        private val source: ExportSource,
        private val salvage: Boolean,
    ) {
        suspend fun writeAll(progress: suspend (ExportProgress) -> Unit) {
            val total = source.itemCount
            val app =
                AppDto(
                    version = "${platform.appInfo.version} (${platform.appInfo.build})",
                    platform = platform.appInfo.platform.wireName,
                    schemaVersion = source.schemaVersion,
                )
            progress(ExportProgress.Writing(0, total))
            sink.writeUtf8("{\n\"format\": \"metime-library-export\",\n\"formatVersion\": 1,\n")
            sink.writeUtf8("\"exportedAt\": \"${platform.clock.now()}\",\n")
            sink.writeUtf8("\"app\": ${exportJson.encodeToString(AppDto.serializer(), app)},\n")
            sink.writeUtf8("\"salvage\": $salvage,\n\"items\": [")
            var written = 0
            for (page in source.itemPages()) {
                page.forEach { item ->
                    sink.writeUtf8(if (written++ == 0) "\n" else ",\n")
                    sink.writeUtf8(exportJson.encodeToString(ItemDto.serializer(), item))
                }
                progress(ExportProgress.Writing(written, total))
            }
            sink.writeUtf8("\n],\n\"playlists\": [")
            source.playlists().forEachIndexed { i, playlist ->
                sink.writeUtf8(if (i == 0) "\n" else ",\n")
                sink.writeUtf8(exportJson.encodeToString(PlaylistDto.serializer(), playlist))
            }
            sink.writeUtf8("\n],\n\"engagementEvents\": [")
            var events = 0
            for (page in source.eventPages()) {
                page.forEach { event ->
                    sink.writeUtf8(if (events++ == 0) "\n" else ",\n")
                    sink.writeUtf8(exportJson.encodeToString(EventDto.serializer(), event))
                }
            }
            sink.writeUtf8("\n],\n\"deletedItemHistory\": [")
            var deleted = 0
            for (page in source.deletedItemPages()) {
                page.forEach { item ->
                    sink.writeUtf8(if (deleted++ == 0) "\n" else ",\n")
                    sink.writeUtf8(exportJson.encodeToString(DeletedItemDto.serializer(), item))
                }
            }
            val settings = exportJson.encodeToString(JsonObject.serializer(), JsonObject(source.settings()))
            sink.writeUtf8("\n],\n\"settings\": $settings\n}\n")
            sink.flush()
        }
    }

    private fun salvageSourceFile(): Path? {
        val locations = platform.locations
        return when (startupState()) {
            // The library itself: a failed migration rolls back, and a newer-version library is never
            // touched. An older backup could be missing everything saved since (T146).
            is StartupState.MigrationFailed ->
                locations.libraryDb.takeIf { fs.exists(it) } ?: newest(locations.backupsDir)
            is StartupState.LibraryRecovered -> newest(locations.quarantineDir)
            else -> null
        }
    }

    private fun newest(folder: Path): Path? =
        if (!fs.exists(folder)) {
            null
        } else {
            fs
                .list(folder)
                .filter { it.name.endsWith(".db") }
                .maxByOrNull { fs.metadata(it).lastModifiedAtMillis ?: 0L }
        }

    private fun workingCopyPath(): Path {
        val work = platform.locations.workDir
        fs.createDirectories(work)
        return work / "salvage-${platform.clock.now().toEpochMilliseconds()}.db"
    }

    private fun copyFiles(
        original: Path,
        copy: Path,
    ) {
        platform.locations.databaseFiles(original).zip(platform.locations.databaseFiles(copy)).forEach { (from, to) ->
            if (fs.exists(from)) fs.copy(from, to)
        }
    }

    private fun failureFor(e: IOException) =
        if (e.isStorageFailure()) ExportFailure.NOT_ENOUGH_SPACE else ExportFailure.IO_ERROR

    private fun freeBytes(): Long = platform.freeSpace.freeBytes(platform.locations.root)

    private fun librarySize(): Long = platform.locations.databaseFiles(platform.locations.libraryDb).sumOf(::sizeOf)

    private fun sizeOf(path: Path): Long = if (fs.exists(path)) fs.metadata(path).size ?: 0 else 0

    private companion object {
        const val TMP = ".tmp"
        const val DATE_LENGTH = 10

        /** JSON is larger than the database; twice its size plus a margin is a safe estimate. */
        const val SPACE_FACTOR = 2L
        const val SPACE_MARGIN = 1_048_576L
    }
}
