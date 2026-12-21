package app.metime.android.music

import android.content.ContentResolver
import android.database.Cursor
import android.net.Uri
import android.provider.DocumentsContract
import app.metime.core.music.ListedFile

/** An audio file found in a picked folder, and the folder it's in (feature 007, research R5). */
internal data class FoundFile(
    val listed: ListedFile,
    /** This phone's player can play it (by its type; research R9). */
    val playable: Boolean,
    /** The document's folder, to find its folder picture. */
    val parentId: String,
) {
    override fun toString(): String = "FoundFile(${listed.size} bytes)"
}

/** A picture in a picked folder: a cover the album may use when its files have none (research R6). */
internal data class FolderPicture(
    val documentId: String,
    val parentId: String,
    /** cover, folder or front: preferred over any other picture. */
    val preferred: Boolean,
    val size: Long,
) {
    override fun toString(): String = "FolderPicture(preferred=$preferred)"
}

/**
 * Walks a folder the user picked with the Storage Access Framework (research R5): child-document
 * queries on [DocumentsContract], depth first with an explicit stack, so a deep tree can't overflow.
 * Names are read only to order files and recognise pictures; they never name an album or a track
 * (FR-010), and are never logged (Constitution X). Runs on a background thread.
 */
internal class FolderWalker(
    private val resolver: ContentResolver,
    private val treeUri: Uri,
) {
    val pictures = mutableListOf<FolderPicture>()

    /** Every audio file below the tree's root, in pages of [MUSIC_LIST_PAGE] for [onPage]. */
    fun walk(onPage: (List<FoundFile>) -> Unit) {
        val root = DocumentsContract.getTreeDocumentId(treeUri)
        val stack = ArrayDeque<Pair<String, String>>().apply { add(root to "") }
        val page = Pager(onPage)
        var visited = 0
        while (stack.isNotEmpty() && visited < MUSIC_MAX_FOLDERS) {
            val (folderId, path) = stack.removeLast()
            visited++
            for (child in children(folderId)) {
                val childPath = if (path.isEmpty()) child.name else "$path/${child.name}"
                when {
                    child.mime == DocumentsContract.Document.MIME_TYPE_DIR -> stack.add(child.id to childPath)
                    isAudio(child.mime, child.name) -> page.add(child.found(childPath, folderId))
                    isPicture(child.mime) ->
                        pictures += FolderPicture(child.id, folderId, isPreferredCover(child.name), child.size)
                }
            }
        }
        page.flush()
    }

    /** Hands found files on [MUSIC_LIST_PAGE] at a time. */
    private class Pager(
        private val onPage: (List<FoundFile>) -> Unit,
    ) {
        private val page = mutableListOf<FoundFile>()

        fun add(file: FoundFile) {
            page += file
            if (page.size == MUSIC_LIST_PAGE) flush()
        }

        fun flush() {
            if (page.isEmpty()) return
            onPage(page.toList())
            page.clear()
        }
    }

    private fun children(folderId: String): List<Child> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, folderId)
        return resolver
            .query(uri, COLUMNS, null, null, null)
            ?.use { cursor ->
                buildList { while (cursor.moveToNext()) Child.read(cursor)?.let(::add) }
            }.orEmpty()
    }

    fun documentUri(documentId: String): Uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId)

    private class Child(
        val id: String,
        val name: String,
        val mime: String,
        val size: Long,
        val modified: Long,
    ) {
        fun found(
            path: String,
            folderId: String,
        ) = FoundFile(ListedFile(id, path, size, modified), isPlayable(mime, name), folderId)

        companion object {
            private const val ID = 0
            private const val NAME = 1
            private const val MIME = 2
            private const val SIZE = 3
            private const val MODIFIED = 4

            fun read(cursor: Cursor): Child? {
                val id = cursor.getString(ID) ?: return null
                return Child(
                    id = id,
                    name = cursor.getString(NAME).orEmpty(),
                    mime = cursor.getString(MIME).orEmpty(),
                    size = if (cursor.isNull(SIZE)) 0 else cursor.getLong(SIZE),
                    modified = if (cursor.isNull(MODIFIED)) 0 else cursor.getLong(MODIFIED),
                )
            }
        }
    }

    companion object {
        const val MUSIC_LIST_PAGE = 500

        /** A picked folder is walked this deep in folders at most: a whole card, not a runaway. */
        private const val MUSIC_MAX_FOLDERS = 20_000

        private val COLUMNS =
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            )

        private val AUDIO_EXTENSIONS =
            setOf("mp3", "m4a", "aac", "flac", "ogg", "oga", "opus", "wav", "wma", "alac", "mp4")

        private val PLAYABLE_MIME =
            setOf(
                "audio/mpeg",
                "audio/mp3",
                "audio/mp4",
                "audio/x-m4a",
                "audio/m4a",
                "audio/aac",
                "audio/aacp",
                "audio/flac",
                "audio/x-flac",
                "audio/ogg",
                "audio/opus",
                "audio/wav",
                "audio/x-wav",
                "audio/vnd.wave",
                "video/mp4",
            )
        private val PLAYABLE_EXTENSIONS = setOf("mp3", "m4a", "aac", "flac", "ogg", "oga", "opus", "wav", "mp4")

        fun isAudio(
            mime: String,
            name: String,
        ): Boolean = mime.startsWith("audio/") || extension(name) in AUDIO_EXTENSIONS

        /** Whether this phone's player can play the file: WMA, for one, it can't (research R9). */
        fun isPlayable(
            mime: String,
            name: String,
        ): Boolean =
            mime.lowercase() in PLAYABLE_MIME ||
                (mime.isBlank() || mime == "application/octet-stream") &&
                extension(name) in PLAYABLE_EXTENSIONS

        private fun isPicture(mime: String) = mime == "image/jpeg" || mime == "image/png" || mime == "image/webp"

        private fun isPreferredCover(name: String): Boolean =
            name.substringBeforeLast('.').lowercase() in setOf("cover", "folder", "front", "albumart")

        private fun extension(name: String) = name.substringAfterLast('.', "").lowercase()
    }
}
