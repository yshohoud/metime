// Kind placeholder seeds are colours.
@file:Suppress("MagicNumber")

package app.metime.core.color

import app.metime.core.library.model.ItemKind
import app.metime.core.logging.coreLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import okio.ByteString.Companion.encodeUtf8
import okio.FileSystem
import okio.IOException
import okio.Path
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.incrementAndFetch
import kotlin.uuid.Uuid

/**
 * Card colours from pictures, worked out once per picture (research.md R6; data-model.md
 * CardColors cache entry.key, CardColors cache entry.palettes). Kept in memory (the
 * [MEMORY_ENTRIES] most recently learned or read) and as small files in [dir], named by the
 * SHA-256 of the picture address so the address itself is never written to disk as a name.
 *
 * Erase calls [clear] first: work that started before it is discarded, never remembered or written
 * back into the emptied cache (FR-009a, FR-022).
 */
@OptIn(ExperimentalAtomicApi::class)
class CardColors internal constructor(
    private val fileSystem: FileSystem,
    private val dir: Path,
    private val engine: ContentColorEngine,
    /** Test seam: works out palettes from pixels. */
    private val compute: suspend (IntArray, Int, Int) -> ContentPalettes = engine::paletteFromImage,
) {
    /** Bumped by [clear]; work that saw an older value is discarded. */
    private val generation = AtomicInt(0)

    /** Held while writing a file and while clearing, so no write lands after [clear] returns. */
    private val fileLock = Mutex()

    /** Immutable map swapped atomically, so [known] is safe on any thread without locks. */
    private val memory = AtomicReference<Map<String, ContentPalettes>>(emptyMap())

    private val kindPalettes: Map<ItemKind, ContentPalettes> =
        mapOf(
            ItemKind.Video to engine.paletteFromSeed(0xFFD13F45.toInt()),
            ItemKind.Playlist to engine.paletteFromSeed(0xFFD13F45.toInt()),
            ItemKind.PodcastEpisode to engine.paletteFromSeed(0xFF8A4FC4.toInt()),
            ItemKind.Article to engine.paletteFromSeed(0xFF128C7E.toInt()),
            ItemKind.Link to engine.paletteFromSeed(0xFF1F78D1.toInt()),
            ItemKind.LocalMedia to engine.paletteFromSeed(0xFFC4621B.toInt()),
            ItemKind.Album to engine.paletteFromSeed(0xFFC4621B.toInt()),
        )

    /** Colours already known for [pictureAddress] (memory, then disk), or null. Fast; any thread. */
    fun known(pictureAddress: String): ContentPalettes? {
        val key = key(pictureAddress)
        inMemory(key)?.let { return it }
        val started = generation.load()
        val fromDisk = read(key) ?: return null
        // A read that raced an erase isn't put back into memory.
        if (generation.load() == started) remember(key, fromDisk)
        return fromDisk
    }

    /** Colours already in memory for [pictureAddress], or null; never touches the disk (for the UI thread). */
    fun remembered(pictureAddress: String): ContentPalettes? = memory.load()[key(pictureAddress)]

    /**
     * Works out the colours from a downsampled picture (at most 128 × 128 ARGB, row by row),
     * remembers them and returns them. Pixels that don't fit fall back to [forKind] for an unknown
     * kind, which is also what a picture without colours gets. Runs off the main thread.
     */
    @Throws(Exception::class)
    suspend fun learn(
        pictureAddress: String,
        pixels: IntArray,
        width: Int,
        height: Int,
    ): ContentPalettes =
        withContext(Dispatchers.Default) {
            // Each side checked on its own, so huge sizes can't overflow the product.
            val usable = width in 1..MAX_SIDE && height in 1..MAX_SIDE && pixels.size >= width * height
            if (!usable) return@withContext forKind(ItemKind.Unknown(""))
            val started = generation.load()
            val palettes = compute(pixels, width, height)
            ensureActive()
            val key = key(pictureAddress)
            fileLock.withLock {
                if (generation.load() == started) {
                    remember(key, palettes)
                    write(key, palettes)
                }
            }
            palettes
        }

    /** Placeholder colours for a kind (no picture, or not loaded yet). */
    fun forKind(kind: ItemKind): ContentPalettes = kindPalettes[kind] ?: engine.brand

    /**
     * Forgets every colour kept in memory and discards work still running. Called by erase before
     * the cache folder goes; once it returns, nothing more is written until the next [learn].
     */
    internal suspend fun clear() {
        fileLock.withLock {
            generation.incrementAndFetch()
            memory.store(emptyMap())
        }
    }

    private fun remember(
        key: String,
        palettes: ContentPalettes,
    ) {
        while (true) {
            val current = memory.load()
            // Insertion order is oldest first, so keeping the last entries keeps the most recent.
            val kept = current.entries.filter { it.key != key }.takeLast(MEMORY_ENTRIES - 1)
            val next = LinkedHashMap<String, ContentPalettes>(kept.size + 1)
            kept.forEach { next[it.key] = it.value }
            next[key] = palettes
            if (memory.compareAndSet(current, next)) return
        }
    }

    private fun inMemory(key: String): ContentPalettes? = memory.load()[key]

    private fun key(pictureAddress: String): String = pictureAddress.encodeUtf8().sha256().hex()

    private fun file(key: String): Path = dir / "$key.json"

    private fun read(key: String): ContentPalettes? =
        try {
            if (!fileSystem.exists(file(key))) return null
            PaletteCodec.decode(fileSystem.read(file(key)) { readUtf8() })
        } catch (e: IOException) {
            coreLog.w { "Couldn't read card colours (${e::class.simpleName})" }
            null
        }

    /** Writes through a temporary file, so a crash never leaves a half-written palette. */
    private fun write(
        key: String,
        palettes: ContentPalettes,
    ) {
        try {
            fileSystem.createDirectories(dir)
            // Unique, so two pictures learned at once never share a temporary file.
            val temp = dir / "$key.${Uuid.random()}.tmp"
            fileSystem.write(temp) { writeUtf8(PaletteCodec.encode(palettes)) }
            fileSystem.atomicMove(temp, file(key))
        } catch (e: IOException) {
            // Colours are worked out again next time; nothing is lost.
            coreLog.w { "Couldn't save card colours (${e::class.simpleName})" }
        }
    }

    private companion object {
        const val MEMORY_ENTRIES = 500
        const val MAX_SIDE = 128
    }
}

/** Card colours as a small JSON array: the light palette's 8 colours, then the dark one's. */
private object PaletteCodec {
    private const val PALETTE_SIZE = 8

    fun encode(palettes: ContentPalettes): String {
        val values = palettes.light.values() + palettes.dark.values()
        return JsonArray(values.map(::JsonPrimitive)).toString()
    }

    fun decode(text: String): ContentPalettes? {
        val values =
            try {
                Json.parseToJsonElement(text).jsonArray.map { it.jsonPrimitive.int }
            } catch (_: SerializationException) {
                return null
            } catch (_: IllegalArgumentException) {
                // Not an array, or not numbers.
                return null
            }
        if (values.size != 2 * PALETTE_SIZE) return null
        val light = palette(values.take(PALETTE_SIZE))
        val dark = palette(values.drop(PALETTE_SIZE))
        return ContentPalettes(light, dark)
    }

    private fun Palette.values() =
        listOf(background, onBackground, surface, onSurface, primary, onPrimary, container, onContainer)

    private fun palette(v: List<Int>) = Palette(v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7])
}
