package app.metime.android.debug

import android.content.Context
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/** File operations behind the debug menu's library actions (debug builds only). */
private const val PAGE_SIZE = 4096
private const val HEADER_SIZE = 100

internal fun libraryFile(context: Context) = File(context.filesDir, "metime/library.db")

/**
 * Replaces the library with the bundled sample. The sample is copied to a temporary file first, so
 * a failed copy (for example out of space) leaves the current library untouched.
 */
internal fun copySampleLibrary(context: Context) {
    val target = libraryFile(context)
    target.parentFile?.mkdirs()
    val temp = File(target.path + ".sample-tmp")
    try {
        context.assets.open("sample-library-10k.db").use { input -> temp.outputStream().use { input.copyTo(it) } }
        listOf("-wal", "-shm").forEach { File(target.path + it).delete() }
        if (!temp.renameTo(target)) throw IOException("Couldn't move the sample library into place")
    } finally {
        temp.delete()
    }
}

internal fun damagePages(db: File) {
    if (!db.exists()) throw IOException("There is no library to damage yet")
    RandomAccessFile(db, "rw").use { file ->
        val pages = (file.length() / PAGE_SIZE).toInt()
        val garbage = ByteArray(PAGE_SIZE) { (it * 31 + 7).toByte() }
        for (page in pages / 2 until minOf(pages, pages / 2 + 3)) {
            file.seek(page.toLong() * PAGE_SIZE)
            file.write(garbage)
        }
    }
}

internal fun destroyHeader(db: File) {
    if (!db.exists()) throw IOException("There is no library to destroy yet")
    RandomAccessFile(db, "rw").use { it.write(ByteArray(HEADER_SIZE) { 0x42 }) }
}
