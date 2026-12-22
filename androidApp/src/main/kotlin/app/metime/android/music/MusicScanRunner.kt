package app.metime.android.music

import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteException
import android.net.Uri
import android.util.Log
import app.metime.android.BuildConfig
import app.metime.android.BuildVariantHooks
import app.metime.android.R
import app.metime.core.AppCore
import app.metime.core.music.AddFolderResult
import app.metime.core.music.FolderAccess
import app.metime.core.music.MusicCoverFetcher
import app.metime.core.music.ReadFile
import app.metime.core.music.ScanReason
import app.metime.core.music.ScanSummary
import app.metime.core.music.ScanTicket
import app.metime.core.music.SkipReason
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException

/** "Reading your music: 120 of 900" (FR-006). */
data class MusicScanProgress(
    val read: Int,
    val total: Int,
)

/**
 * Reads the folders the user picked into albums (feature 007 T029, contracts/folder-scan.md): walks
 * a folder, asks the core which files are new or changed, reads their tags 25 at a time and hands
 * each batch over, so albums appear while the rest are read. Runs in the session's scope, so leaving
 * the screen doesn't stop it. Only tree URIs the user granted are read.
 */
class MusicScanRunner(
    context: Context,
    private val core: AppCore,
    private val scope: CoroutineScope,
    /** Album covers online, after each scan (research R14). */
    private val covers: MusicCoverFetcher =
        MusicCoverHttp(BuildConfig.VERSION_NAME, BuildVariantHooks.LOOKUP_ALLOWS_LOCAL_ADDRESSES),
) {
    private val app = context.applicationContext
    private val resolver = app.contentResolver
    private val reader = TagReader(app)
    private val running = Mutex()
    private val shown = MutableStateFlow<MusicScanProgress?>(null)

    /** Cover lookups (minutes of gentle requests), cancelled by [stop] so closing never waits for them. */
    private val coverWork = SupervisorJob(scope.coroutineContext[Job])

    /** Short messages about picking a folder, shown over any area. */
    val notices = MutableSharedFlow<String>(extraBufferCapacity = 4)

    /** Non-null while a folder is being read. */
    val progress: StateFlow<MusicScanProgress?> = shown.asStateFlow()

    /** The folder the user just picked: kept readable across restarts, added, then read. */
    fun add(treeUri: Uri) {
        try {
            resolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: SecurityException) {
            Log.w(TAG, "Folder access not kept: ${e::class.simpleName}")
            notices.tryEmit(app.getString(R.string.music_folder_not_kept))
            return
        }
        scope.launch {
            val folderId =
                when (val added = core.music.addFolder(treeUri.toString(), null)) {
                    is AddFolderResult.Added -> added.folderId
                    is AddFolderResult.AlreadyAdded -> {
                        notices.tryEmit(app.getString(R.string.music_folder_already_added))
                        added.folderId
                    }
                }
            val summary = scan(folderId, treeUri, ScanReason.ADDED)
            if (summary != null && summary.albumsAdded == 0 && summary.skipped > 0) {
                notices.tryEmit(app.getString(R.string.music_nothing_playable))
            }
            findCovers()
        }
    }

    /** Every folder again, for what changed while MeTime was closed (research R3). */
    fun rescan(reason: ScanReason) {
        scope.launch {
            val folders =
                try {
                    core.music.folders()
                } catch (e: IllegalStateException) {
                    Log.w(TAG, "Folders unavailable: ${e::class.simpleName}")
                    return@launch
                }
            folders.forEach { scan(it.id, Uri.parse(it.platformRef), reason) }
            if (folders.isNotEmpty()) findCovers()
        }
    }

    /**
     * Covers online for albums without a sharp one, when the setting is on (the core decides), and
     * only in builds allowed to ask (development builds until MetaBrainz confirms, constitution 2.6.0).
     */
    private fun findCovers() {
        if (!BuildVariantHooks.MUSIC_COVERS_ONLINE_ALLOWED) return
        (scope + coverWork).launch(Dispatchers.IO) {
            try {
                val found = core.music.findCovers(covers)
                if (found > 0) Log.i(TAG, "Album covers found online: $found")
            } catch (e: SQLiteException) {
                Log.w(TAG, "Album covers not saved: ${e::class.simpleName}")
            }
        }
    }

    /** Cancels any cover lookup going on; the session calls it as it closes (Erase all data, a new core). */
    fun stop() {
        coverWork.cancel()
        core.music.stopCovers()
    }

    private suspend fun scan(
        folderId: String,
        treeUri: Uri,
        reason: ScanReason,
    ): ScanSummary? =
        running.withLock {
            scanLocked(folderId, treeUri, reason)
        }

    private suspend fun scanLocked(
        folderId: String,
        treeUri: Uri,
        reason: ScanReason,
    ): ScanSummary? {
        val ticket = core.music.beginScan(folderId, reason) ?: return null
        var complete = false
        var summary: ScanSummary? = null
        try {
            withContext(Dispatchers.IO) { complete = read(ticket, treeUri) }
            core.music.setAccess(folderId, FolderAccess.Ok)
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            Log.w(TAG, "Folder no longer readable: ${e::class.simpleName}")
            core.music.setAccess(folderId, FolderAccess.Revoked)
        } catch (e: FileNotFoundException) {
            Log.w(TAG, "Folder out of reach: ${e::class.simpleName}")
            core.music.setAccess(folderId, FolderAccess.Unreachable)
        } catch (e: IllegalArgumentException) {
            // A tree that's gone (the card taken out) can read as a bad document ID.
            Log.w(TAG, "Folder out of reach: ${e::class.simpleName}")
            core.music.setAccess(folderId, FolderAccess.Unreachable)
        } catch (e: SQLiteException) {
            // The library couldn't take the batch (a full disk): what was merged stays; nothing is removed.
            Log.w(TAG, "Music not saved: ${e::class.simpleName}")
            complete = false
        } finally {
            withContext(NonCancellable) {
                summary = core.music.finishScan(ticket, complete)
                shown.value = null
            }
        }
        return summary
    }

    /** True when the whole folder was listed and read. */
    private suspend fun read(
        ticket: ScanTicket,
        treeUri: Uri,
    ): Boolean {
        val walker = FolderWalker(resolver, treeUri)
        val found = mutableListOf<FoundFile>()
        val listedAll = walker.walk { found += it }
        val wanted =
            found.chunked(FolderWalker.MUSIC_LIST_PAGE).flatMap { page ->
                val need = core.music.listing(ticket, page.map { it.listed }).toSet()
                page.filter { it.listed.fileRef in need }
            }
        val covers = CoverWriter(resolver, File(core.music.coverDirectory))
        shown.value = MusicScanProgress(0, wanted.size)
        var done = 0
        for (batch in wanted.chunked(MUSIC_BATCH)) {
            // Offered once per folder in every batch: a batch can regroup a folder into a new album.
            val coveredFolders = mutableSetOf<String>()
            val reads =
                batch.map { file ->
                    if (!file.playable) {
                        ReadFile(file.listed.fileRef, tags = null, playable = false, skip = SkipReason.CantPlayHere)
                    } else {
                        val read = reader.read(walker.documentUri(file.listed.fileRef))
                        val cover =
                            read.picture
                                ?.takeIf { file.parentId !in coveredFolders }
                                ?.let(covers::fromBytes)
                                ?.also { coveredFolders += file.parentId }
                                ?: folderPicture(walker, covers, file, coveredFolders)
                        ReadFile(
                            file.listed.fileRef,
                            read.tags,
                            cover = cover,
                            playable = read.tags != null,
                            skip = if (read.tags == null) SkipReason.CantRead else null,
                        )
                    }
                }
            core.music.tags(ticket, reads)
            done += batch.size
            shown.value = MusicScanProgress(done, wanted.size)
        }
        return listedAll
    }

    /** The folder's own picture, once per folder, when its files have none (research R6). */
    private fun folderPicture(
        walker: FolderWalker,
        covers: CoverWriter,
        file: FoundFile,
        coveredFolders: MutableSet<String>,
    ) = if (file.parentId in coveredFolders) {
        null
    } else {
        val here = walker.pictures.filter { it.parentId == file.parentId && it.size in 1..MUSIC_PICTURE_MAX_BYTES }
        val best = here.firstOrNull { it.preferred } ?: here.singleOrNull()
        best?.let { covers.fromDocument(walker.documentUri(it.documentId)) }?.also { coveredFolders += file.parentId }
    }

    private companion object {
        const val TAG = "MusicScan"
        const val MUSIC_BATCH = 25
        const val MUSIC_PICTURE_MAX_BYTES = 20L * 1024 * 1024
    }
}
