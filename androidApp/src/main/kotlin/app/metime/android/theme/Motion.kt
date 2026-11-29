package app.metime.android.theme

import android.provider.Settings
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext

/** True when the system's animator duration scale is 0 ("Remove animations"). */
val LocalReduceMotion = staticCompositionLocalOf { false }

@Composable
fun rememberReduceMotion(): Boolean {
    val resolver = LocalContext.current.contentResolver
    return remember(resolver) {
        Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
}

/** Expressive springs normally; the calmer standard scheme when motion is reduced (R10). */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
fun motionScheme(reduceMotion: Boolean): MotionScheme =
    if (reduceMotion) MotionScheme.standard() else MotionScheme.expressive()

/**
 * A content entrance: rise and fade, staggered by [index]. With reduced motion, nothing moves
 * (the content is simply there).
 */
fun entrance(
    index: Int,
    reduceMotion: Boolean,
): EnterTransition =
    if (reduceMotion) {
        EnterTransition.None
    } else {
        val delay = index * Tokens.Motion.ENTRANCE_STAGGER_MS
        fadeIn(tween(Tokens.Motion.MEDIUM_MS, delayMillis = delay)) +
            slideInVertically(tween(Tokens.Motion.MEDIUM_MS, delayMillis = delay)) { it / RISE_FRACTION }
    }

private const val RISE_FRACTION = 6
