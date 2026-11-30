package app.metime.android.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.metime.android.theme.Tokens

// Marks drawn over a card's picture (feature 002 FR-005): play button, badges, progress bar.

/**
 * A play button over videos, episodes and media files, as in feed apps (decorative: the card's
 * label already says what it is, and opening items comes later, FR-013).
 */
@Composable
internal fun PlayButton(modifier: Modifier = Modifier) =
    Box(modifier.size(PLAY_BUTTON).background(Scrim, CircleShape), contentAlignment = Alignment.Center) {
        Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(PLAY_ICON))
    }

/** Light text on a dark scrim: readable over any picture (white on 70 % black is at least 8:1). */
@Composable
internal fun Badge(
    text: String,
    modifier: Modifier = Modifier,
) = Text(
    text,
    style = MaterialTheme.typography.labelMedium,
    color = Color.White,
    modifier =
        modifier
            .background(Scrim, RoundedCornerShape(Tokens.Radius.s))
            .padding(horizontal = Tokens.Spacing.xs, vertical = Tokens.Spacing.xxs / 2),
)

/** A thin bar along the picture's bottom edge; the track keeps it visible on light pictures. */
@Composable
internal fun ProgressBar(
    fraction: Float,
    colour: Color,
    modifier: Modifier = Modifier,
) = Box(modifier.fillMaxWidth().height(PROGRESS_HEIGHT).background(Scrim)) {
    Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(PROGRESS_HEIGHT).background(colour))
}

private val PLAY_BUTTON = 56.dp
private val PLAY_ICON = 36.dp
private val PROGRESS_HEIGHT = 4.dp
