package app.metime.android.shell

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import app.metime.android.theme.LocalPalette
import app.metime.android.theme.LocalReduceMotion
import app.metime.android.theme.Tokens
import app.metime.android.theme.entrance

/**
 * An area with no content (FR-005, FR-015a, FR-015d): illustration, large expressive headline,
 * explanation and next step on a palette-tinted backdrop, with a staggered entrance that is off
 * when the system removes animations.
 */
@Composable
fun EmptyState(
    tag: String,
    @DrawableRes illustration: Int,
    headline: String,
    body: String,
    nextStep: String,
    /** A smaller line under the next step, for example how to keep MeTime handy in the share list. */
    tip: String? = null,
) {
    val palette = LocalPalette.current
    val backdrop =
        Brush.verticalGradient(
            0f to Color(palette.container).copy(alpha = BACKDROP_ALPHA),
            BACKDROP_FADE to Color(palette.background),
        )
    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .background(backdrop)
                .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier =
                Modifier
                    .verticalScroll(rememberScrollState())
                    .widthIn(max = Tokens.Layout.readableWidth)
                    .padding(horizontal = Tokens.Spacing.l, vertical = Tokens.Spacing.xxl),
            verticalArrangement = Arrangement.spacedBy(Tokens.Spacing.m, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Entering(0) {
                Image(
                    painter = painterResource(illustration),
                    // Decorative: the headline says the same thing.
                    contentDescription = null,
                    colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.size(Tokens.Layout.illustrationSize),
                )
            }
            Entering(1) {
                Text(
                    headline,
                    style = MaterialTheme.typography.headlineLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { heading() },
                )
            }
            Entering(2) {
                Text(
                    body,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                    textAlign = TextAlign.Center,
                )
            }
            NextStep(nextStep)
            if (tip != null) Tip(tip)
        }
    }
}

/** The next step, in a tonal capsule (container and on-container meet AA). Enters last. */
@Composable
private fun NextStep(text: String) =
    Entering(NEXT_STEP_ORDER) {
        Surface(
            shape = RoundedCornerShape(Tokens.Radius.l),
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ) {
            Text(
                text,
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = Tokens.Spacing.l, vertical = Tokens.Spacing.s),
            )
        }
    }

/** A smaller line under the next step. Enters after it. */
@Composable
private fun Tip(text: String) =
    Entering(TIP_ORDER) {
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }

@Composable
private fun Entering(
    index: Int,
    content: @Composable () -> Unit,
) {
    val reduceMotion = LocalReduceMotion.current
    val state = remember { MutableTransitionState(reduceMotion).apply { targetState = true } }
    AnimatedVisibility(visibleState = state, enter = entrance(index, reduceMotion)) { content() }
}

private const val NEXT_STEP_ORDER = 3
private const val TIP_ORDER = 4
private const val BACKDROP_ALPHA = 0.55f
private const val BACKDROP_FADE = 0.35f
