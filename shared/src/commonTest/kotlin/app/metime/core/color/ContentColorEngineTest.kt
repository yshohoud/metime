package app.metime.core.color

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** T053: every palette the engine produces meets WCAG 2.1 AA, from images and from seeds (FR-015b). */
class ContentColorEngineTest {
    private val engine = ContentColorEngine(brandSeed = BRAND)

    /** Every role pair a palette promises, as (background, foreground). */
    private fun pairs(p: Palette) =
        listOf(
            "background" to (p.background to p.onBackground),
            "surface" to (p.surface to p.onSurface),
            "primary" to (p.primary to p.onPrimary),
            "container" to (p.container to p.onContainer),
        )

    private fun assertAccessible(
        palettes: ContentPalettes,
        what: String,
    ) {
        for ((mode, palette) in listOf("light" to palettes.light, "dark" to palettes.dark)) {
            for ((role, colors) in pairs(palette)) {
                val ratio = Contrast.ratio(colors.first, colors.second)
                assertTrue(ratio >= Contrast.AA_TEXT, "$what $mode $role contrast $ratio < 4.5")
            }
        }
    }

    /** Synthetic "images": the kinds of artwork thumbnails actually contain. */
    private fun corpus(): Map<String, IntArray> {
        val size = 64 * 64
        val images = mutableMapOf<String, IntArray>()
        for (hue in 0 until 360 step 30) {
            images["solid hue $hue"] = IntArray(size) { hsvToArgb(hue.toFloat(), 0.9f, 0.8f) }
        }
        images["near white"] = IntArray(size) { 0xFFFAFAFA.toInt() }
        images["near black"] = IntArray(size) { 0xFF050505.toInt() }
        images["mid grey"] = IntArray(size) { 0xFF808080.toInt() }
        images["neon yellow"] = IntArray(size) { 0xFFF5FF00.toInt() }
        images["gradient"] = IntArray(size) { i -> hsvToArgb((i % 64) * 5.6f, 0.7f, 0.3f + (i / 64) / 100f) }
        val rng = Random(7)
        images["noise"] = IntArray(size) { 0xFF000000.toInt() or rng.nextInt(0x1000000) }
        images["two tone"] = IntArray(size) { i -> if (i % 2 == 0) 0xFFE53935.toInt() else 0xFF1E88E5.toInt() }
        return images
    }

    @Test
    fun palettesFromImagesMeetAA() {
        corpus().forEach { (name, pixels) -> assertAccessible(engine.paletteFromImage(pixels, 64, 64), name) }
    }

    @Test
    fun palettesFromAThousandRandomSeedsMeetAA() {
        val rng = Random(42)
        repeat(1_000) {
            val seed = 0xFF000000.toInt() or rng.nextInt(0x1000000)
            assertAccessible(engine.paletteFromSeed(seed), "seed #${(seed and 0xFFFFFF).toString(16)}")
        }
    }

    @Test
    fun theBrandPaletteComesFromTheBrandSeedAndMeetsAA() {
        assertAccessible(engine.brand, "brand")
        // Light primary is the brand colour itself, which reaches 5.12:1 with white (research.md R9).
        assertEquals(BRAND, engine.brand.light.primary)
        // In dark mode body text never sits on the seed itself (4.10:1 on black): a lighter tone is used.
        assertTrue(engine.brand.dark.primary != BRAND)
    }

    @Test
    fun theSameInputAlwaysGivesTheSamePalettes() {
        val pixels = corpus().getValue("gradient")
        assertEquals(engine.paletteFromImage(pixels, 64, 64), engine.paletteFromImage(pixels, 64, 64))
        assertEquals(engine.paletteFromSeed(0xFF00897B.toInt()), engine.paletteFromSeed(0xFF00897B.toInt()))
    }

    @Test
    fun anImageWithNoUsableColourFallsBackToTheBrand() {
        val empty = IntArray(64 * 64) { 0x00000000 }
        assertEquals(engine.brand, engine.paletteFromImage(empty, 64, 64))
    }

    @Test
    fun contrastMatchesKnownValues() {
        assertEquals(21.0, Contrast.ratio(0xFF000000.toInt(), 0xFFFFFFFF.toInt()), 0.01)
        assertEquals(5.12, Contrast.ratio(BRAND, 0xFFFFFFFF.toInt()), 0.01)
        assertEquals(4.10, Contrast.ratio(BRAND, 0xFF000000.toInt()), 0.01)
    }

    private fun hsvToArgb(
        h: Float,
        s: Float,
        v: Float,
    ): Int {
        val c = v * s
        val x = c * (1 - kotlin.math.abs((h / 60f) % 2 - 1))
        val m = v - c
        val (r, g, b) =
            when ((h / 60).toInt() % 6) {
                0 -> Triple(c, x, 0f)
                1 -> Triple(x, c, 0f)
                2 -> Triple(0f, c, x)
                3 -> Triple(0f, x, c)
                4 -> Triple(x, 0f, c)
                else -> Triple(c, 0f, x)
            }

        fun ch(f: Float) = ((f + m) * 255).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (ch(r) shl 16) or (ch(g) shl 8) or ch(b)
    }

    private companion object {
        const val BRAND = 0xFF515EE7.toInt()
    }
}
