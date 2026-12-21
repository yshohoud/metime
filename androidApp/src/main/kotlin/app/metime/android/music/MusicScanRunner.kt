package app.metime.android.music

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import app.metime.core.AppCore
import app.metime.core.music.AddFolderResult
import app.metime.core.music.FolderAccess
import app.metime.core.music.ReadFile
import app.metime.core.music.ScanReason
import app.metime.core.music.ScanTicket
import app.metime.core.music.SkipReason
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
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
) {
    private val app = context.applicationContext
    private val resolver = app.contentResolver
    private val reader = TagReader(app)
    private val running = Mutex()
    private val shown = MutableStateFlow<MusicScanProgress?>(null)

    /** Non-null while a folder is being read. */
    val progress: StateFlow<MusicScanProgress?> = shown.asStateFlow()

    /** The folder the user just picked: kept readable across restarts, added, then read. */
    fun add(treeUri: Uri) {
        try {
            resolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: SecurityException) {
            Log.w(TAG, "Folder access not kept: ${e::class.simpleName}")
            return
        }
        scope.launch {
            val folderId =
                when (val added = core.music.addFolder(treeUri.toString(), null)) {
                    is AddFolderResult.Added -> added.folderId
                    is AddFolderResult.AlreadyAdded -> added.folderId
                }
            scan(folderId, treeUri, ScanReason.ADDED)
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
        }
    }

    private suspend fun scan(
        folderId: String,
        treeUri: Uri,
        reason: ScanReason,
    ) = running.withLock {
        val ticket = core.music.beginScan(folderId, reason) ?: return@withLock
        var complete = false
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
        } finally {
            withContext(kotlinx.coroutines.NonCancellable) {
                core.music.finishScan(ticket, complete)
                shown.value = null
            }
        }
    }

    /** True when the whole folder was listed and read. */
    private suspend fun read(
        ticket: ScanTicket,
        treeUri: Uri,
    ): Boolean {
        val walker = FolderWalker(resolver, treeUri)
        val found = mutableListOf<FoundFile>()
        walker.walk { found += it }
        val wanted =
            found.chunked(FolderWalker.MUSIC_LIST_PAGE).flatMap { page ->
                val need = core.music.listing(ticket, page.map { it.listed }).toSet()
                page.filter { it.listed.fileRef in need }
            }
        val covers = CoverWriter(resolver, File(core.music.coverDirectory))
        val coveredFolders = mutableSetOf<String>()
        shown.value = MusicScanProgress(0, wanted.size)
        var done = 0
        for (batch in wanted.chunked(MUSIC_BATCH)) {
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
        return true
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
