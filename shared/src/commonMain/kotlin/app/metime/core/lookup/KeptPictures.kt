package app.metime.core.lookup

import app.metime.core.platform.PlatformServices
import okio.Path
import okio.use

/**
 * Pictures kept as item data in `pictures/<itemId>.jpg` (FR-015a, FR-015b): card-sized JPEGs made
 * by the platform's own image code, written whole (temporary file, then rename).
 */
internal class KeptPictures(
    private val platform: PlatformServices,
) {
    private val fs = platform.fileSystem
    private val dir = platform.locations.picturesDir

    fun path(itemId: String): Path = dir / "$itemId.jpg"

    fun exists(itemId: String): Boolean = fs.exists(path(itemId))

    fun remove(itemId: String) = fs.delete(path(itemId), mustExist = false)

    /** Gives item [to] the picture kept for item [from] (a merge, research.md R5). */
    fun move(
        from: String,
        to: String,
    ) = fs.atomicMove(path(from), path(to))

    /** Makes the card picture from [encoded] and stores it. False when the picture can't be used. */
    fun store(
        itemId: String,
        encoded: ByteArray,
    ): Boolean {
        val jpeg = platform.lookup.pictures.cardJpeg(encoded, MAX_SIDE) ?: return false
        fs.createDirectories(dir)
        val temporary = dir / "$itemId.jpg.tmp"
        fs.delete(temporary, mustExist = false)
        fs.openReadWrite(temporary, mustCreate = true).use { handle ->
            handle.write(0, jpeg, 0, jpeg.size)
            handle.flush()
        }
        fs.atomicMove(temporary, path(itemId))
        return true
    }

    companion object {
        /** The long side of a kept picture (research.md R6a). */
        const val MAX_SIDE = 1_280
    }
}
