// Colour science: WCAG formulas and Material tone steps are the constants themselves.
@file:Suppress("MagicNumber")

package app.metime.core.color

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** WCAG 2.1 contrast between two opaque ARGB colours (FR-015b). */
object Contrast {
    /** Body text and small icons. */
    const val AA_TEXT = 4.5

    /** Large text and controls. */
    const val AA_LARGE = 3.0

    fun ratio(
        a: Int,
        b: Int,
    ): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    /** Relative luminance (WCAG 2.1, sRGB). */
    fun luminance(argb: Int): Double {
        fun channel(shift: Int): Double {
            val c = ((argb shr shift) and 0xFF) / 255.0
            return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
    }
}
