package app.metime.android.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * Follows the system light/dark theme (FR-012). Brand-seeded placeholder palette; replaced by the
 * content-color engine and Material 3 Expressive theme in US2 (T062).
 */
@Composable
fun MeTimeTheme(content: @Composable () -> Unit) {
    val colors =
        if (isSystemInDarkTheme()) {
            darkColorScheme(primary = Color(0xFFBCC2FF), onPrimary = Color(0xFF1B2678))
        } else {
            lightColorScheme(primary = Color(0xFF515EE7), onPrimary = Color.White)
        }
    MaterialTheme(colorScheme = colors, content = content)
}
