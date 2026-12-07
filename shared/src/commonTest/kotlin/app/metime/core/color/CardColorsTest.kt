package app.metime.core.color

import app.metime.core.fakes.TestPlatformServices
import app.metime.core.library.model.ItemKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T008: data-model.md CardColors cache entry (research.md R6; contracts/library-feed-api.md). */
class CardColorsTest {
    private val platform = TestPlatformServices()
    private val fs = platform.services.fileSystem
    private val dir = platform.locations.paletteCacheDir
    private val engine = ContentColorEngine()

    private fun colors() = CardColors(fs, dir, engine)

    private val red = IntArray(16 * 16) { 0xFFD03030.toInt() }
    private val teal = IntArray(16 * 16) { 0xFF1A9A8A.toInt() }

    private fun Palette.pairs() =
        listOf(
            background to onBackground,
            surface to onSurface,
            primary to onPrimary,
            container to onContainer,
        )

    private fun ContentPalettes.meetsAa() =
        listOf(light, dark).all { p -> p.pairs().all { (bg, fg) -> Contrast.ratio(fg, bg) >= 4.5 } }

    @Test
    fun learnedColoursMeetAaAndAreRememberedInMemory() =
        runTest {
            val c = colors()
            assertNull(c.known("https://a.example/1.jpg"))
            val learned = c.learn("https://a.example/1.jpg", red, 16, 16)
            assertTrue(learned.meetsAa())
            assertEquals(learned, c.known("https://a.example/1.jpg"))
        }

    @Test
    fun learnedColoursSurviveARestartThroughTheCacheFolder() =
        runTest {
            val learned = colors().learn("https://a.example/1.jpg", red, 16, 16)
            assertTrue(fs.list(dir).isNotEmpty())
            val afterRestart = colors()
            assertEquals(learned, afterRestart.known("https://a.example/1.jpg"))
        }

    @Test
    fun cacheFilesAreNamedByAHashNotTheAddress() =
        runTest {
            colors().learn("https://a.example/secret-name.jpg", red, 16, 16)
            val names = fs.list(dir).map { it.name }
            assertTrue(names.none { "secret" in it || "example" in it }, names.toString())
        }

    @Test
    fun anUnreadableCacheFileIsIgnoredAndReplaced() =
        runTest {
            colors().learn("https://a.example/1.jpg", red, 16, 16)
            val file = fs.list(dir).single()
            fs.write(file) { writeUtf8("{not json") }
            val c = colors()
            assertNull(c.known("https://a.example/1.jpg"))
            val again = c.learn("https://a.example/1.jpg", teal, 16, 16)
            assertEquals(again, colors().known("https://a.example/1.jpg"))
        }

    @Test
    fun differentPicturesGetDifferentColours() =
        runTest {
            val c = colors()
            assertNotEquals(
                c.learn("https://a.example/red.jpg", red, 16, 16),
                c.learn("https://a.example/teal.jpg", teal, 16, 16),
            )
        }

    @Test
    fun badPixelsFallBackToTheKindColoursWithoutThrowing() =
        runTest {
            val c = colors()
            val wrongSize = c.learn("https://a.example/bad.jpg", IntArray(3), 16, 16)
            assertEquals(c.forKind(ItemKind.Unknown("?")), wrongSize)
            val tooBig = c.learn("https://a.example/big.jpg", IntArray(1024 * 1024), 1024, 1024)
            assertEquals(c.forKind(ItemKind.Unknown("?")), tooBig)
        }

    @Test
    fun eachKindHasStableAaPlaceholderColours() {
        val c = colors()
        val kinds =
            listOf(ItemKind.Video, ItemKind.PodcastEpisode, ItemKind.Article, ItemKind.Link, ItemKind.LocalMedia)
        kinds.forEach { kind ->
            assertEquals(c.forKind(kind), colors().forKind(kind))
            assertTrue(c.forKind(kind).meetsAa(), kind.raw)
        }
        assertEquals(kinds.size, kinds.map { c.forKind(it) }.toSet().size)
        // A YouTube playlist wears the video colours.
        assertEquals(c.forKind(ItemKind.Video), c.forKind(ItemKind.Playlist))
        assertNotNull(c.forKind(ItemKind.Unknown("hologram")))
    }

    @Test
    fun colourWorkStillRunningWhenEraseClearsIsDiscarded() =
        runTest {
            val reached = CompletableDeferred<Unit>()
            val gate = CompletableDeferred<Unit>()
            val c =
                CardColors(fs, dir, engine) { pixels, w, h ->
                    reached.complete(Unit)
                    gate.await()
                    engine.paletteFromImage(pixels, w, h)
                }
            val learning = async(Dispatchers.Default) { c.learn("https://a.example/1.jpg", red, 16, 16) }
            withContext(Dispatchers.Default) { reached.await() }
            // What erase does: forget, then delete the cache folder.
            c.clear()
            fs.deleteRecursively(dir)
            gate.complete(Unit)
            learning.await()
            assertTrue(!fs.exists(dir), "nothing written back after erase")
            assertNull(c.known("https://a.example/1.jpg"))
        }

    @Test
    fun hugeSizesThatOverflowAreRejectedNotRead() =
        runTest {
            val c = colors()
            assertEquals(
                c.forKind(ItemKind.Unknown("?")),
                c.learn("https://a.example/x.jpg", IntArray(4), 65_536, 65_536),
            )
        }

    @Test
    fun darkCardsAreDarkAndLightCardsAreLight() {
        val c = colors()
        val kinds =
            listOf(ItemKind.Video, ItemKind.PodcastEpisode, ItemKind.Article, ItemKind.Link, ItemKind.LocalMedia)
        kinds.forEach { kind ->
            val p = c.forKind(kind)
            val light = Contrast.luminance(p.light.container)
            val dark = Contrast.luminance(p.dark.container)
            assertTrue(dark < 0.2, "${kind.raw} dark container luminance $dark")
            assertTrue(light > 0.4, "${kind.raw} light container luminance $light")
        }
    }

    @Test
    fun clearForgetsColoursInMemory() =
        runTest {
            val c = colors()
            c.learn("https://a.example/1.jpg", red, 16, 16)
            fs.deleteRecursively(dir)
            c.clear()
            assertNull(c.known("https://a.example/1.jpg"))
        }
}
