package app.metime.core.music

import app.cash.sqldelight.coroutines.asFlow
import app.metime.core.library.LibraryConnection
import app.metime.core.lookup.KeptPictures
import app.metime.core.platform.PlatformServices
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.IOException
import okio.Path
import okio.Path.Companion.toPath
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.AtomicReference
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
    /** "Find album covers online" (constitution III, "Album covers for local music"). */
    private val coversOnline: () -> Boolean = { false },
) {
    /** Told the album about to play, on the library thread: a playlist playing stops (006 FR-048). */
    internal var beforePlay: (itemId: String) -> Unit = {}

    private val pictures = KeptPictures(platform)
    private val coverRun = AtomicBoolean(false)

    /** Set when covers are asked for while a run is going: the run then makes another pass. */
    private val coverAgain = AtomicBoolean(false)

    /** The pass running, so [stopCovers] can cancel it. */
    private val coverPass = AtomicReference<Job?>(null)

    /** After a busy answer: no run before this time (ms), and how long the last wait was. */
    private val coverWaitUntil = AtomicLong(0)
    private val coverBackoff = AtomicLong(0)
    private val tickets = AtomicLong(0)

    /**
     * The cover matching rules' version ([MusicCoverSearch.MUSIC_COVER_MATCHER_VERSION]); albums
     * not found by an older one are looked up again. Tests set it to stand for an app update.
     */
    internal var coverMatcherVersion: Int = MusicCoverSearch.MUSIC_COVER_MATCHER_VERSION

    /** The same for artists' photos ([MusicArtistSearch.MUSIC_ARTIST_MATCHER_VERSION]). */
    internal var photoMatcherVersion: Int = MusicArtistSearch.MUSIC_ARTIST_MATCHER_VERSION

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

    private fun repository(): MusicRepository? =
        connection()?.let {
            MusicRepository(it, ::keepCover, ::dropCover, photoMatcherVersion)
        }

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
                repository.bringBackAlbums(it.id, now())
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

    /** The user started an album (not each of its tracks): the app says so before it plays. */
    @Throws(Exception::class)
    suspend fun starting(itemId: String) = withContext(dispatcher) { beforePlay(itemId) }

    /** Where the player is in a track ([ended]: it played to its end); never finishes the album (FR-030). */
    @Throws(Exception::class)
    suspend fun played(
        trackId: String,
        atSeconds: Long,
        ended: Boolean,
    ) = withContext(dispatcher) { repository()?.played(trackId, atSeconds, ended, now()) }

    /**
     * Looks up covers online for albums that have none or only a small one (research R14), then the
     * artist's photo for those left without any picture (research R15), when
     * "Find album covers online" is on. Returns how many covers it found. One run at a time: asked
     * while one is going, that run makes another pass for albums added since, and this returns 0.
     * A busy or unreachable service ends the run and leaves the services alone for a while (15
     * minutes, doubling up to a day). The network requests run on the caller's thread, the
     * library's work on the library thread; [stopCovers] (and closing the library) cancels the run.
     */
    suspend fun findCovers(fetcher: MusicCoverFetcher): Int {
        var found = 0
        while (true) {
            if (!coversOnline() || now() < coverWaitUntil.load()) return found
            if (!coverRun.compareAndSet(expectedValue = false, newValue = true)) {
                // Flagged before trying again, so the run either sees it after its pass or has ended.
                coverAgain.store(true)
                if (!coverRun.compareAndSet(expectedValue = false, newValue = true)) return found
            }
            val pass =
                try {
                    coverAgain.store(false)
                    cancellablePass(fetcher)
                } finally {
                    coverRun.store(false)
                }
            found += pass.found
            if (pass.stopped || !coverAgain.load()) return found
        }
    }

    /**
     * Cancels the cover run going on, if any, and the request it's waiting on; the apps call it as
     * they close, and closing the library and turning "Find album covers online" off do.
     */
    fun stopCovers() {
        coverPass.load()?.cancel()
    }

    private class CoverPass(
        val found: Int,
        /** Ended early (busy, the setting off, the library closed, cancelled): no further pass. */
        val stopped: Boolean,
    )

    private suspend fun cancellablePass(fetcher: MusicCoverFetcher): CoverPass =
        coroutineScope {
            var pass = CoverPass(0, stopped = true)
            // Kept before it starts, so a close that comes while it runs always finds it.
            val job = launch(start = CoroutineStart.LAZY) { pass = runCoverPass(fetcher) }
            coverPass.store(job)
            try {
                job.join()
            } finally {
                coverPass.compareAndSet(job, null)
            }
            pass
        }

    private suspend fun runCoverPass(fetcher: MusicCoverFetcher): CoverPass {
        val jobs =
            withContext(dispatcher) { repository()?.pictures?.coverJobs(coverMatcherVersion) }
                ?: return CoverPass(0, stopped = true)
        val covers = MusicCovers(fetcher, coversOnline)
        var found = 0
        for (job in jobs) {
            when (if (coversOnline()) lookUpAndSave(covers, job) else CoverSaved.STOPPED) {
                CoverSaved.STORED -> found++
                CoverSaved.RECORDED -> Unit
                CoverSaved.STOPPED, CoverSaved.NOT_STORED, CoverSaved.CLOSED -> return CoverPass(found, stopped = true)
            }
        }
        return artistPhotoPass(covers, found)
    }

    /** Then the artists' photos for the albums still without any picture (research R15). */
    private suspend fun artistPhotoPass(
        covers: MusicCovers,
        coversFound: Int,
    ): CoverPass {
        var found = coversFound
        val jobs =
            withContext(dispatcher) { repository()?.pictures?.artistPhotoJobs(coverMatcherVersion) }
                ?: return CoverPass(found, stopped = true)
        for (job in jobs) {
            val saved =
                if (coversOnline()) {
                    settle(covers.artistPhoto(job)) { savePhoto(job, it) }
                } else {
                    CoverSaved.STOPPED
                }
            when (saved) {
                CoverSaved.STORED -> found++
                CoverSaved.RECORDED -> Unit
                CoverSaved.STOPPED, CoverSaved.NOT_STORED, CoverSaved.CLOSED -> return CoverPass(found, stopped = true)
            }
        }
        return CoverPass(found, stopped = false)
    }

    private suspend fun lookUpAndSave(
        covers: MusicCovers,
        job: MusicCoverJob,
    ): CoverSaved = settle(covers.lookUp(job)) { save(job, it) }

    /** Ends the run when the services or the setting say so, else keeps what was found with [save]. */
    private suspend fun settle(
        outcome: MusicCovers.Outcome,
        save: (MusicCovers.Outcome) -> CoverSaved,
    ): CoverSaved {
        if (outcome is MusicCovers.Outcome.Stop) {
            backOff(outcome.retryAfterSeconds)
            return CoverSaved.STOPPED
        }
        if (outcome == MusicCovers.Outcome.Off) return CoverSaved.STOPPED
        coverBackoff.store(0)
        // Turned off while the album was looked up: what was found is dropped, nothing recorded.
        if (!coversOnline()) return CoverSaved.STOPPED
        // Stored and recorded together, even if the run is cancelled meanwhile: no picture left unrecorded.
        return withContext(dispatcher + NonCancellable) { save(outcome) }
    }

    /**
     * A busy, unreachable or refusing service: no run for 15 minutes, then twice as long after each
     * such answer in a row, up to a day; or longer when the service's Retry-After asks for it (also
     * at most a day).
     */
    private fun backOff(retryAfterSeconds: Long?) {
        val wait = (coverBackoff.load() * 2).coerceIn(MUSIC_COVER_BACKOFF_FIRST_MILLIS, MUSIC_COVER_BACKOFF_MAX_MILLIS)
        coverBackoff.store(wait)
        val asked =
            retryAfterSeconds
                ?.coerceIn(0, MUSIC_COVER_BACKOFF_MAX_MILLIS / MILLIS_PER_SECOND)
                ?.times(MILLIS_PER_SECOND) ?: 0
        coverWaitUntil.store(now() + maxOf(wait, asked))
    }

    private enum class CoverSaved {
        /** The cover is the album's picture now. */
        STORED,

        /** Recorded as not found, or the album no longer wants one (deleted, or a sharp cover meanwhile). */
        RECORDED,

        /** The picture couldn't be written (a full disk): nothing recorded, tried again another run. */
        NOT_STORED,

        /** The library closed. */
        CLOSED,

        /** The service was busy or out of reach, or the setting was turned off: the run ends. */
        STOPPED,
    }

    /** On the library thread: stores what [outcome] found, if the album still wants it, and records it. */
    private fun save(
        job: MusicCoverJob,
        outcome: MusicCovers.Outcome,
    ): CoverSaved {
        val repository = repository() ?: return CoverSaved.CLOSED
        if (!repository.pictures.stillWantsCover(job.itemId, coverMatcherVersion)) return CoverSaved.RECORDED
        if (outcome == MusicCovers.Outcome.TryAgain) {
            repository.pictures.coverTryFailed(job.itemId, coverMatcherVersion, now())
            return CoverSaved.RECORDED
        }
        if (outcome is MusicCovers.Outcome.Found) {
            val stored =
                try {
                    pictures.store(job.itemId, outcome.picture)
                } catch (_: IOException) {
                    return CoverSaved.NOT_STORED
                }
            if (stored) {
                repository.pictures.coverLookedUp(job.itemId, outcome.side, coverMatcherVersion, now())
                return CoverSaved.STORED
            }
        }
        // Not found, or a picture that can't be decoded: not asked about again (by these matching rules).
        repository.pictures.coverLookedUp(
            job.itemId,
            foundSide = null,
            matcherVersion = coverMatcherVersion,
            now = now(),
        )
        return CoverSaved.RECORDED
    }

    private fun savePhoto(
        job: ArtistPhotoJob,
        outcome: MusicCovers.Outcome,
    ): CoverSaved {
        val repository = repository() ?: return CoverSaved.CLOSED
        if (!repository.pictures.stillWantsArtistPhoto(job.itemId, coverMatcherVersion)) return CoverSaved.RECORDED
        if (outcome == MusicCovers.Outcome.TryAgain) {
            repository.pictures.artistPhotoTryFailed(job.itemId, now())
            return CoverSaved.RECORDED
        }
        val photo = outcome as? MusicCovers.Outcome.Photo
        val stored =
            try {
                photo != null && pictures.store(job.itemId, photo.picture)
            } catch (_: IOException) {
                return CoverSaved.NOT_STORED
            }
        val outdated = repository.pictures.artistPhotoLookedUp(job.itemId, photo?.credit?.takeIf { stored }, now())
        if (outdated) dropCover(job.itemId)
        return if (stored) CoverSaved.STORED else CoverSaved.RECORDED
    }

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
        const val MUSIC_COVER_BACKOFF_FIRST_MILLIS = 15L * 60 * 1000
        const val MUSIC_COVER_BACKOFF_MAX_MILLIS = 24L * 60 * 60 * 1000
        const val MILLIS_PER_SECOND = 1_000L
    }
}
