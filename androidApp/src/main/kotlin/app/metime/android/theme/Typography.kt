package app.metime.android.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDirection

private val base = Typography()

/**
 * Material 3 type scale with the token sizes and heavier, expressive headlines. Sizes are in sp, so
 * they follow the system font scale (FR-014).
 */
val MeTimeTypography: Typography =
    base
        .run {
            copy(
                displayMedium = base.displayMedium.with(Tokens.Type.displaySize, Tokens.Type.displayWeight),
                headlineLarge = base.headlineLarge.with(Tokens.Type.headlineSize, Tokens.Type.headlineWeight),
                headlineMedium = base.headlineMedium.copy(fontWeight = Tokens.Type.headlineWeight),
                titleLarge = base.titleLarge.with(Tokens.Type.titleSize, Tokens.Type.titleWeight),
                titleMedium = base.titleMedium.copy(fontWeight = Tokens.Type.titleWeight),
                bodyLarge = base.bodyLarge.copy(fontSize = Tokens.Type.bodySize, fontWeight = Tokens.Type.bodyWeight),
                labelLarge =
                    base.labelLarge.copy(
                        fontSize = Tokens.Type.labelSize,
                        fontWeight = Tokens.Type.labelWeight,
                    ),
            )
        }.withContentDirection()

/**
 * Each paragraph takes its direction from its own text (FR-014, T067): an English sentence keeps its
 * full stop on the right in a right-to-left layout, and translated text reads correctly either way.
 */
private fun Typography.withContentDirection(): Typography {
    fun TextStyle.content() = copy(textDirection = TextDirection.Content)
    return copy(
        displayLarge = displayLarge.content(),
        displayMedium = displayMedium.content(),
        displaySmall = displaySmall.content(),
        headlineLarge = headlineLarge.content(),
        headlineMedium = headlineMedium.content(),
        headlineSmall = headlineSmall.content(),
        titleLarge = titleLarge.content(),
        titleMedium = titleMedium.content(),
        titleSmall = titleSmall.content(),
        bodyLarge = bodyLarge.content(),
        bodyMedium = bodyMedium.content(),
        bodySmall = bodySmall.content(),
        labelLarge = labelLarge.content(),
        labelMedium = labelMedium.content(),
        labelSmall = labelSmall.content(),
    )
}

private fun TextStyle.with(
    size: androidx.compose.ui.unit.TextUnit,
    weight: androidx.compose.ui.text.font.FontWeight,
) = copy(fontSize = size, fontWeight = weight, lineHeight = size * LINE_HEIGHT)

private const val LINE_HEIGHT = 1.2f
