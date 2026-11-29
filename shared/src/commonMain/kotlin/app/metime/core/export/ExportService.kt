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
import okio.BufferedSink
import okio.IOException
import okio.Path
import okio.buffer
import okio.use
import kotlin.coroutines.CoroutineContext

/**
 * Exports the whole library to one JSON file (T096, FR-020, FR-021, research.md R7). The file is
 * written to a temporary name, flushed and renamed; only then is [ExportProgress.Completed]
 * emitted. Cancelling collection deletes the temporary file.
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
            val source = DatabaseSource(open.database, LibraryConnection.schemaVersion(open.driver))
            write(source, salvage = false, neededBytes = librarySize() * SPACE_FACTOR + SPACE_MARGIN)
        }.flowOn(libraryContext)

    /**
     * "Export what can be read" (FR-010): after [StartupState.MigrationFailed], from the
     * pre-migration backup (or the untouched library); after [StartupState.LibraryRecovered], from
     * the quarantined copy. Neither file is ever modified.
     */
    fun salvageExport(): Flow<ExportProgress> =
        flow {
            val original = salvageSourceFile()
            if (original == null) {
                emit(ExportProgress.Failed(ExportFailure.LIBRARY_UNREADABLE))
                return@flow
            }
            val copy = workingCopy(original)
            try {
                val drivers = platform.databaseDrivers
                val driver = drivers.open(copy, foreignKeys = false)
                try {
                    val source = SalvageSource(driver, drivers::isCorruption, platform.clock.now())
                    write(source, salvage = true, neededBytes = sizeOf(copy) * SPACE_FACTOR + SPACE_MARGIN)
                } finally {
                    driver.close()
                }
            } finally {
                platform.locations.databaseFiles(copy).forEach { fs.delete(it, mustExist = false) }
            }
        }.flowOn(libraryContext)

    /** Removes temporary files left by an export that was interrupted (startup step). */
    internal fun removeLeftovers() {
        if (!fs.exists(dir)) return
        fs.list(dir).filter { it.name.endsWith(TMP) }.forEach { fs.delete(it, mustExist = false) }
    }

    private suspend fun FlowCollector<ExportProgress>.write(
        source: ExportSource,
        salvage: Boolean,
        neededBytes: Long,
    ) {
        fs.createDirectories(dir)
        if (platform.freeSpace.freeBytes(platform.locations.root) < neededBytes) {
            emit(ExportProgress.Failed(ExportFailure.NOT_ENOUGH_SPACE))
            return
        }
        // Earlier exports in the cache have been shared already; keep only the new one.
        fs.list(dir).forEach { fs.delete(it, mustExist = false) }
        val date =
            platform.clock
                .now()
                .toString()
                .take(DATE_LENGTH)
        val final = dir / "MeTime-Export-$date.json"
        val tmp = dir / (final.name + TMP)
        var moved = false
        try {
            fs.sink(tmp).buffer().use { sink -> ExportWriter(sink, source, salvage).writeAll { emit(it) } }
            fs.atomicMove(tmp, final)
            moved = true
            emit(ExportProgress.Completed(final.toString(), source.itemCount))
        } catch (e: IOException) {
            coreLog.w { "Export failed: ${e::class.simpleName}" }
            emit(
                ExportProgress.Failed(
                    if (e.isStorageFailure()) ExportFailure.NOT_ENOUGH_SPACE else ExportFailure.IO_ERROR,
                ),
            )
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
            val settings = kotlinx.serialization.json.JsonObject(source.settings())
            sink.writeUtf8(
                "\n],\n\"settings\": ${exportJson.encodeToString(
                    kotlinx.serialization.json.JsonObject
                        .serializer(),
                    settings,
                )}\n}\n",
            )
            sink.flush()
        }
    }

    private fun salvageSourceFile(): Path? {
        val locations = platform.locations
        return when (startupState()) {
            is StartupState.MigrationFailed ->
                newest(locations.backupsDir) ?: locations.libraryDb.takeIf { fs.exists(it) }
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

    private fun workingCopy(original: Path): Path {
        val work = platform.locations.workDir
        fs.createDirectories(work)
        val copy = work / "salvage-${platform.clock.now().toEpochMilliseconds()}.db"
        platform.locations.databaseFiles(original).zip(platform.locations.databaseFiles(copy)).forEach { (from, to) ->
            if (fs.exists(from)) fs.copy(from, to)
        }
        return copy
    }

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
