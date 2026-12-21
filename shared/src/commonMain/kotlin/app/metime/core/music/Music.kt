package app.metime.core.music

import app.cash.sqldelight.coroutines.asFlow
import app.metime.core.library.LibraryConnection
import app.metime.core.lookup.KeptPictures
import app.metime.core.platform.PlatformServices
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import okio.IOException
import okio.Path
import okio.Path.Companion.toPath
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.incrementAndFetch

/** What adding a folder did (contracts/local-music-api.md). */
sealed interface AddFolderResult {
    data class Added(
        val folderId: String,
    ) : AddFolderResult

    /** The folder was added before: scanning it again finds anything new. */
    data class AlreadyAdded(
        val folderId: String,
    ) : AddFolderResult
}

/** A folder the user added: [platformRef] is how the app reaches it (an Android tree URI, an iOS bookmark). */
data class MusicFolderRef(
    val id: String,
    val platformRef: String,
    val access: FolderAccess,
) {
    override fun toString(): String = "MusicFolderRef(access=$access)"
}

/** Why a scan runs (research R3). */
enum class ScanReason { ADDED, OPENED, FOREGROUND }

/** A scan in progress; hand it back with each step. */
class ScanTicket internal constructor(
    val folderId: String,
    internal val number: Long,
) {
    override fun toString(): String = "ScanTicket(#$number)"
}

/** What a scan did, for the "reading" banner and its end (FR-006, FR-044). */
data class ScanSummary(
    val albumsAdded: Int,
    val albumsChanged: Int,
    val tracksRemoved: Int,
    /** Files that can't play here and belong to no album. */
    val skipped: Int,
)

/** After each batch: what the Library gained so far. */
data class BatchResult(
    val albumsAdded: Int,
    val albumsChanged: Int,
)

/**
 * Music albums from folders the user picked (feature 007, contracts/local-music-api.md). The apps
 * walk folders and read tags; everything else (which files to read, grouping, names, order, what
 * changed) is decided here. Suspend functions run on the library thread.
 */
@OptIn(ExperimentalAtomicApi::class)
@Suppress("TooManyFunctions")
class Music internal constructor(
    private val platform: PlatformServices,
    private val dispatcher: CoroutineDispatcher,
    private val connection: () -> LibraryConnection?,
    private val autoPlayNext: () -> Boolean = { true },
) {
    private val pictures = KeptPictures(platform)
    private val tickets = AtomicLong(0)

    /** Scans running, by folder; only touched on the library thread. */
    private val scans = HashMap<String, ScanState>()

    private class ScanState(
        val ticket: ScanTicket,
    ) {
        val listed = HashMap<String, ListedFile>()
        var added = 0
        var changed = 0
        var skipped = 0
    }

    private fun now(): Long = platform.clock.now().toEpochMilliseconds()

    private fun repository(): MusicRepository? = connection()?.let { MusicRepository(it, ::keepCover, ::dropCover) }

    /** Whether a track that ends is followed by the album's next one ("Play next automatically", FR-031). */
    fun playsNext(): Boolean = autoPlayNext()

    /** Where the apps write reduced covers for [ReadFile.cover]; the core removes them once read. */
    val coverDirectory: String get() = (platform.locations.workDir / MUSIC_COVER_DIR).toString()

    /** Adds the folder the user picked ([platformRef]: Android tree URI, iOS bookmark) (FR-001). */
    suspend fun addFolder(
        platformRef: String,
        displayName: String?,
    ): AddFolderResult =
        withContext(dispatcher) {
            val repository = checkNotNull(repository()) { "the library isn't open" }
            repository.folderByRef(platformRef)?.let {
                // Picking a folder again brings back albums deleted from the Library (US3).
                repository.forgetRemovedAlbums()
                return@withContext AddFolderResult.AlreadyAdded(it.id)
            }
            AddFolderResult.Added(repository.addFolder(platformRef, displayName, now()))
        }

    /**
     * Starts scanning [folderId], or null when a scan of it is running already, or when [reason] is
     * [ScanReason.FOREGROUND] and it finished less than 5 minutes ago (research R3).
     */
    suspend fun beginScan(
        folderId: String,
        reason: ScanReason,
    ): ScanTicket? =
        withContext(dispatcher) {
            val repository = repository() ?: return@withContext null
            val folder = repository.folder(folderId) ?: return@withContext null
            if (folderId in scans) return@withContext null
            val finished = folder.last_scan_finished_at
            if (reason == ScanReason.FOREGROUND && finished != null && now() - finished < MUSIC_RESCAN_MILLIS) {
                return@withContext null
            }
            val ticket = ScanTicket(folderId, tickets.incrementAndFetch())
            scans[folderId] = ScanState(ticket)
            repository.scanStarted(folderId, now())
            ticket
        }

    /** A page of the folder's files; returns the references whose tags the app must read. */
    suspend fun listing(
        ticket: ScanTicket,
        files: List<ListedFile>,
    ): List<String> =
        withContext(dispatcher) {
            val state = state(ticket) ?: return@withContext emptyList()
            files.forEach { state.listed[it.fileRef] = it }
            repository()?.needed(ticket.folderId, files).orEmpty()
        }

    /** Files whose tags were read; their albums show at once (FR-006). */
    suspend fun tags(
        ticket: ScanTicket,
        batch: List<ReadFile>,
    ): BatchResult =
        withContext(dispatcher) {
            val state = state(ticket) ?: return@withContext BatchResult(0, 0)
            val repository = repository()
            val files = batch.mapNotNull { read -> state.listed[read.fileRef]?.let { ScannedFile(it, read) } }
            try {
                if (repository == null || repository.folder(ticket.folderId) == null || files.isEmpty()) {
                    return@withContext BatchResult(0, 0)
                }
                val outcome = repository.merge(ticket.folderId, files, now())
                state.added += outcome.albumsAdded
                state.changed += outcome.albumsChanged
                state.skipped += outcome.skippedWithoutAlbum
                BatchResult(outcome.albumsAdded, outcome.albumsChanged)
            } finally {
                batch.mapNotNull { it.cover }.forEach(::discard)
            }
        }

    /**
     * Ends the scan. Only a [complete] listing removes tracks whose files have gone (FR-040): a walk
     * cut short (the card taken out) removes nothing.
     */
    suspend fun finishScan(
        ticket: ScanTicket,
        complete: Boolean,
    ): ScanSummary =
        withContext(dispatcher) {
            val state = state(ticket) ?: return@withContext ScanSummary(0, 0, 0, 0)
            scans.remove(ticket.folderId)
            val repository = repository()
            val removed =
                if (complete && repository?.folder(ticket.folderId) != null) {
                    repository.removeGone(ticket.folderId, state.listed.keys, now()).tracksRemoved
                } else {
                    0
                }
            repository?.scanFinished(ticket.folderId, now())
            ScanSummary(state.added, state.changed, removed, state.skipped)
        }

    /** The folders added, for scanning them again when MeTime opens (research R3). */
    @Throws(Exception::class)
    suspend fun folders(): List<MusicFolderRef> =
        withContext(dispatcher) {
            repository()?.folders().orEmpty().map {
                MusicFolderRef(
                    it.id,
                    it.platform_ref,
                    FolderAccess.from(it.access),
                )
            }
        }

    /** What the app found when it last tried to reach the folder (FR-040). */
    @Throws(Exception::class)
    suspend fun setAccess(
        folderId: String,
        access: FolderAccess,
    ) = withContext(dispatcher) { repository()?.setAccess(folderId, access, now()) }

    /** The album for its screen, or null when it's gone (FR-021). */
    @Throws(Exception::class)
    suspend fun album(itemId: String): AlbumDetail? =
        withContext(dispatcher) { repository()?.album(itemId, pictures.path(itemId).toString()) }

    /** Emits whenever the album or its tracks change, so its screen reads them again. */
    fun albumChanges(itemId: String): Flow<Unit> {
        val db = connection()?.database ?: return emptyFlow()
        return db.musicAlbumQueries
            .changeProbe(itemId)
            .asFlow()
            .map { }
    }

    /** Where the player is in a track ([ended]: it played to its end); never finishes the album (FR-030). */
    @Throws(Exception::class)
    suspend fun played(
        trackId: String,
        atSeconds: Long,
        ended: Boolean,
    ) = withContext(dispatcher) { repository()?.played(trackId, atSeconds, ended, now()) }

    private fun state(ticket: ScanTicket): ScanState? = scans[ticket.folderId]?.takeIf { it.ticket === ticket }

    /** Keeps a cover the app reduced (research R6); only files in [coverDirectory], at most 20 MB. */
    private fun keepCover(
        itemId: String,
        cover: CoverCandidate,
    ): Boolean {
        val path = coverPath(cover) ?: return false
        return try {
            val size = platform.fileSystem.metadataOrNull(path)?.size ?: return false
            size in 1..MUSIC_COVER_MAX_BYTES &&
                pictures.store(itemId, platform.fileSystem.read(path) { readByteArray() })
        } catch (_: IOException) {
            false
        }
    }

    private fun dropCover(itemId: String) {
        try {
            pictures.remove(itemId)
        } catch (_: IOException) {
            // Left behind: the next erase or repair removes it.
        }
    }

    private fun discard(cover: CoverCandidate) {
        val path = coverPath(cover) ?: return
        try {
            platform.fileSystem.delete(path, mustExist = false)
        } catch (_: IOException) {
            // Left for the work folder's own clean-up.
        }
    }

    private fun coverPath(cover: CoverCandidate): Path? {
        val path = cover.jpegPath.toPath(normalize = true)
        val dir = (platform.locations.workDir / MUSIC_COVER_DIR).normalized()
        return path.takeIf { it.parent == dir }
    }

    private companion object {
        const val MUSIC_COVER_DIR = "music-covers"
        const val MUSIC_COVER_MAX_BYTES = 20L * 1024 * 1024
        const val MUSIC_RESCAN_MILLIS = 5L * 60 * 1000
    }
}
