package app.metime.android.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle

private val base = Typography()

/**
 * Material 3 type scale with the token sizes and heavier, expressive headlines. Sizes are in sp, so
 * they follow the system font scale (FR-014).
 */
val MeTimeTypography: Typography =
    base.copy(
        displayMedium = base.displayMedium.with(Tokens.Type.displaySize, Tokens.Type.displayWeight),
        headlineLarge = base.headlineLarge.with(Tokens.Type.headlineSize, Tokens.Type.headlineWeight),
        headlineMedium = base.headlineMedium.copy(fontWeight = Tokens.Type.headlineWeight),
        titleLarge = base.titleLarge.with(Tokens.Type.titleSize, Tokens.Type.titleWeight),
        titleMedium = base.titleMedium.copy(fontWeight = Tokens.Type.titleWeight),
        bodyLarge = base.bodyLarge.copy(fontSize = Tokens.Type.bodySize, fontWeight = Tokens.Type.bodyWeight),
        labelLarge = base.labelLarge.copy(fontSize = Tokens.Type.labelSize, fontWeight = Tokens.Type.labelWeight),
    )

private fun TextStyle.with(
    size: androidx.compose.ui.unit.TextUnit,
    weight: androidx.compose.ui.text.font.FontWeight,
) = copy(fontSize = size, fontWeight = weight, lineHeight = size * LINE_HEIGHT)

private const val LINE_HEIGHT = 1.2f
