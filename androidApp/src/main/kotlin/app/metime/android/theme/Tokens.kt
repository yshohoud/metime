// Generated from design/tokens.json by ./gradlew generateTokens. Don't edit.
@file:Suppress("MagicNumber")

package app.metime.android.theme

import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object Tokens {
    const val BRAND_SEED: Int = 0xFF515EE7.toInt()

    object Spacing {
        val xxs = 4.dp
        val xs = 8.dp
        val s = 12.dp
        val m = 16.dp
        val l = 24.dp
        val xl = 32.dp
        val xxl = 48.dp
    }

    object Radius {
        val s = 8.dp
        val m = 16.dp
        val l = 28.dp
        val xl = 40.dp
    }

    object Layout {
        val readableWidth = 640.dp
        val illustrationSize = 180.dp
    }

    object Links {
        const val PRIVACY_POLICY = "https://example.com/metime/privacy"
        const val SUPPORT = "https://example.com/metime/support"
    }

    object Motion {
        const val SHORT_MS = 150
        const val MEDIUM_MS = 300
        const val LONG_MS = 500
        const val ENTRANCE_STAGGER_MS = 60
    }

    object Type {
        val displaySize = 45.sp
        val displayWeight = FontWeight(800)
        val headlineSize = 32.sp
        val headlineWeight = FontWeight(800)
        val titleSize = 22.sp
        val titleWeight = FontWeight(700)
        val bodySize = 16.sp
        val bodyWeight = FontWeight(400)
        val labelSize = 14.sp
        val labelWeight = FontWeight(600)
    }
}
