// Colour science: WCAG formulas and Material tone steps are the constants themselves.
@file:Suppress("MagicNumber")

package app.metime.core.color

import com.materialkolor.hct.Hct
import com.materialkolor.palettes.TonalPalette
import com.materialkolor.quantize.QuantizerCelebi
import com.materialkolor.score.Score
import kotlin.math.max

data class Palette(
    val background: Int,
    val onBackground: Int,
    val surface: Int,
    val onSurface: Int,
    val primary: Int,
    val onPrimary: Int,
    val container: Int,
    val onContainer: Int,
)

data class ContentPalettes(
    val light: Palette,
    val dark: Palette,
)

/**
 * Colour from content (research.md R9, contracts/shared-core-api.md, Content color): quantize the
 * artwork, pick the best seed, build HCT tonal palettes, and shift tones until every `x`/`onX`
 * pair reaches WCAG AA (4.5:1). Pure and deterministic; safe to call from any thread.
 */
class ContentColorEngine(
    val brandSeed: Int = BRAND_SEED,
) {
    /** The palettes used when there's no artwork. */
    val brand: ContentPalettes = paletteFromSeed(brandSeed)

    /** [pixels] is a downsampled image (at most 128 × 128), ARGB, row by row. Run it off the main thread. */
    fun paletteFromImage(
        pixels: IntArray,
        width: Int,
        height: Int,
    ): ContentPalettes {
        require(width > 0 && height > 0 && pixels.size >= width * height) { "pixels don't match the size" }
        require(width * height <= MAX_PIXELS) { "downsample the image to at most 128 × 128 first" }
        // Transparent pixels aren't part of the artwork.
        val opaque = pixels.copyOf(width * height).filter { (it ushr 24) == 0xFF }.toIntArray()
        if (opaque.isEmpty()) return brand
        val counts = QuantizerCelebi.quantize(opaque, MAX_COLORS)
        val seed = Score.score(counts, desired = 1, fallbackColorArgb = null).firstOrNull() ?: return brand
        return paletteFromSeed(seed)
    }

    fun paletteFromSeed(argb: Int): ContentPalettes {
        val seed = argb or OPAQUE
        val hct = Hct.fromInt(seed)
        val accent = TonalPalette.fromHueAndChroma(hct.hue, max(hct.chroma, MIN_ACCENT_CHROMA))
        val neutral = TonalPalette.fromHueAndChroma(hct.hue, NEUTRAL_CHROMA)
        // A seed that already reads well under white text is used as is (the brand: 5.12:1).
        val lightPrimary = if (Contrast.ratio(seed, WHITE) >= Contrast.AA_TEXT) seed else accent.tone(40)
        val light =
            Palette(
                background = neutral.tone(98),
                onBackground = neutral.tone(10),
                surface = neutral.tone(95),
                onSurface = neutral.tone(10),
                primary = lightPrimary,
                onPrimary = WHITE,
                container = accent.tone(90),
                onContainer = accent.tone(10),
            ).accessible(accent, neutral)
        val dark =
            Palette(
                background = neutral.tone(6),
                onBackground = neutral.tone(90),
                surface = neutral.tone(12),
                onSurface = neutral.tone(90),
                primary = accent.tone(80),
                onPrimary = accent.tone(20),
                container = accent.tone(30),
                onContainer = accent.tone(90),
            ).accessible(accent, neutral)
        return ContentPalettes(light, dark)
    }

    /** Moves each foreground tone away from its background until the pair passes AA. */
    private fun Palette.accessible(
        accent: TonalPalette,
        neutral: TonalPalette,
    ): Palette {
        fun fix(
            bg: Int,
            fg: Int,
            palette: TonalPalette,
        ): Int {
            if (Contrast.ratio(bg, fg) >= Contrast.AA_TEXT) return fg
            val bgTone = Hct.fromInt(bg).tone
            // Light foregrounds on dark backgrounds, dark on light.
            val towardLight = bgTone < MID_TONE
            val start = Hct.fromInt(fg).tone.toInt()
            val tones = if (towardLight) start..100 else start downTo 0
            return tones.map { palette.tone(it) }.firstOrNull { Contrast.ratio(bg, it) >= Contrast.AA_TEXT }
                ?: if (towardLight) WHITE else BLACK
        }
        return copy(
            onBackground = fix(background, onBackground, neutral),
            onSurface = fix(surface, onSurface, neutral),
            onPrimary = fix(primary, onPrimary, accent),
            onContainer = fix(container, onContainer, accent),
        )
    }

    companion object {
        /** #515EE7, RGB 81, 94, 231 (research.md R9). */
        const val BRAND_SEED: Int = 0xFF515EE7.toInt()
        private const val OPAQUE = 0xFF000000.toInt()
        private const val WHITE = 0xFFFFFFFF.toInt()
        private const val BLACK = 0xFF000000.toInt()
        private const val MAX_PIXELS = 128 * 128
        private const val MAX_COLORS = 128
        private const val MIN_ACCENT_CHROMA = 36.0
        private const val NEUTRAL_CHROMA = 6.0
        private const val MID_TONE = 50.0
    }
}
