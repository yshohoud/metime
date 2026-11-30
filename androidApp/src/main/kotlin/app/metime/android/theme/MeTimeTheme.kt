package app.metime.android.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import app.metime.core.color.ContentColorEngine
import app.metime.core.color.ContentPalettes
import app.metime.core.color.Palette

/** The brand palettes, built once: the engine is pure, so every caller gets the same colours. */
val BrandPalettes: ContentPalettes by lazy { ContentColorEngine(Tokens.BRAND_SEED).brand }

/** The palette in use, for content-tinted surfaces such as empty-state backdrops. */
val LocalPalette = staticCompositionLocalOf { BrandPalettes.light }

/** Whether the theme in use is dark; content-coloured cards pick their palette by it. */
val LocalDarkTheme = staticCompositionLocalOf { false }

/**
 * Follows the system light/dark theme (FR-012) and maps the content-colour engine's palettes,
 * which meet WCAG AA by construction (FR-015b), onto Material 3 (T062). Motion follows the
 * system animation setting (FR-015c).
 */
@Composable
fun MeTimeTheme(
    palettes: ContentPalettes = BrandPalettes,
    dark: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val palette = if (dark) palettes.dark else palettes.light
    val scheme = remember(palette, dark) { palette.toColorScheme(dark) }
    val reduceMotion = rememberReduceMotion()
    CompositionLocalProvider(
        LocalPalette provides palette,
        LocalDarkTheme provides dark,
        LocalReduceMotion provides reduceMotion,
    ) {
        MaterialTheme(
            colorScheme = scheme,
            typography = MeTimeTypography,
            motionScheme = motionScheme(reduceMotion),
            content = content,
        )
    }
}

internal fun Palette.toColorScheme(dark: Boolean): ColorScheme {
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = Color(primary),
        onPrimary = Color(onPrimary),
        primaryContainer = Color(container),
        onPrimaryContainer = Color(onContainer),
        secondaryContainer = Color(container),
        onSecondaryContainer = Color(onContainer),
        background = Color(background),
        onBackground = Color(onBackground),
        surface = Color(surface),
        onSurface = Color(onSurface),
        surfaceContainer = Color(surface),
        surfaceContainerLow = Color(background),
        surfaceContainerHigh = Color(surface),
        surfaceVariant = Color(surface),
        onSurfaceVariant = Color(onSurface),
        surfaceTint = Color(primary),
    )
}
