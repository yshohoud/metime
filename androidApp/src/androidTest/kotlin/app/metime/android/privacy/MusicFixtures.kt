package app.metime.android.privacy

import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import app.metime.android.music.TagReader
import app.metime.core.AppCore
import app.metime.core.music.AddFolderResult
import app.metime.core.music.ListedFile
import app.metime.core.music.ReadFile
import app.metime.core.music.ScanReason
import app.metime.core.music.SkipReason
import java.io.File

/**
 * The fixture music folder (T003, `assets/music`) added and scanned through the core's own entry
 * points, its files read by the app's TagReader, as MusicScanRunner does. SAF can't be driven from
 * tests (research R12), so the files are copied to the app's cache and read from there.
 */
internal object MusicFixtures {
    private const val MUSIC_FIXTURE_ASSETS = "music"
    private const val MUSIC_FIXTURE_REF = "content://app.metime.test.fixtures/tree/music"

    suspend fun scan(core: AppCore) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext
        val dir = File(app.cacheDir, "music-fixture").apply { deleteRecursively() }
        val files = copy(instrumentation.context.assets, MUSIC_FIXTURE_ASSETS, dir)
        val folderId =
            when (val added = core.music.addFolder(MUSIC_FIXTURE_REF, "Music")) {
                is AddFolderResult.Added -> added.folderId
                is AddFolderResult.AlreadyAdded -> added.folderId
            }
        val ticket = checkNotNull(core.music.beginScan(folderId, ScanReason.ADDED))
        val listed =
            files.map { (path, file) -> ListedFile("ref:$path", path, file.length(), file.lastModified()) }
        val wanted = core.music.listing(ticket, listed).toSet()
        val reader = TagReader(app)
        val reads =
            files.filter { (path, _) -> "ref:$path" in wanted }.map { (path, file) ->
                if (path.endsWith(".wma")) {
                    ReadFile("ref:$path", tags = null, playable = false, skip = SkipReason.CantPlayHere)
                } else {
                    val tags = reader.read(Uri.fromFile(file)).tags
                    val skip = if (tags == null) SkipReason.CantRead else null
                    ReadFile("ref:$path", tags, playable = tags != null, skip = skip)
                }
            }
        core.music.tags(ticket, reads)
        core.music.finishScan(ticket, complete = true)
    }

    /** The audio files under [path] in [assets], copied below [into], by their path from [path]. */
    private fun copy(
        assets: android.content.res.AssetManager,
        path: String,
        into: File,
        relative: String = "",
    ): List<Pair<String, File>> =
        assets.list(path).orEmpty().flatMap { name ->
            val child = "$path/$name"
            val rel = if (relative.isEmpty()) name else "$relative/$name"
            val inner = assets.list(child).orEmpty()
            when {
                inner.isNotEmpty() -> copy(assets, child, into, rel)
                name.endsWith(".jpg") -> emptyList()
                else -> {
                    val out = File(into, rel).apply { parentFile?.mkdirs() }
                    assets.open(child).use { input -> out.outputStream().use { input.copyTo(it) } }
                    listOf(rel to out)
                }
            }
        }
}
