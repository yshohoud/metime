package app.metime.android.open

import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.metime.android.R
import app.metime.android.theme.Tokens
import app.metime.core.open.EmbedNotice
import app.metime.core.open.Fallback
import app.metime.core.open.PlayerErrorKind
import app.metime.core.open.ViewerPlan
import app.metime.core.open.ViewerUpdate

/** What the embed viewer shows besides the player. */
internal class EmbedViewerState {
    var noticePending by mutableStateOf(false)
    var cantShow by mutableStateOf<ViewerUpdate.CantShow?>(null)
    var finished by mutableStateOf(false)

    /** "Mark as finished" failed (disk full, library busy): said, never shown as done. */
    var markFailed by mutableStateOf(false)

    /** This device's WebView can't limit the player's messages to MeTime's page. */
    var unsupported by mutableStateOf(false)
}

internal class EmbedViewerActions(
    val close: () -> Unit,
    val acceptNotice: () -> Unit,
    val openInApp: () -> Unit,
    val openInBrowser: () -> Unit,
    val openInAppBrowser: () -> Unit,
    val tryAgain: () -> Unit,
    val markFinished: () -> Unit,
    val appName: String?,
)

/**
 * The embed viewer's screen: MeTime's own controls in one row at the top, then the player or post
 * below them. Nothing of MeTime's is ever drawn over the player (YouTube RMF, research R11); the
 * notice and can't-show messages take the player's place instead of covering it.
 */
@Composable
internal fun EmbedViewerScreen(
    plan: ViewerPlan.Embedded,
    web: EmbedWebView,
    state: EmbedViewerState,
    fullScreen: View?,
    actions: EmbedViewerActions,
) {
    Box(Modifier.fillMaxSize()) {
        // Hidden from screen readers while the player is full screen over it.
        Box(if (fullScreen != null) Modifier.clearAndSetSemantics {} else Modifier) {
            ViewerContent(plan, web, state, actions)
        }
        // The player's own full screen on top; the web view stays in place underneath (batch 3 review).
        if (fullScreen != null) AndroidView({ fullScreen }, Modifier.fillMaxSize().background(Color.Black))
    }
}

@Composable
private fun ViewerContent(
    plan: ViewerPlan.Embedded,
    web: EmbedWebView,
    state: EmbedViewerState,
    actions: EmbedViewerActions,
) {
    val post = !plan.tracksPlayback
    // What the top row already offers isn't repeated under a "can't show" message.
    val inRow = setOf(Fallback.OPEN_IN_APP, Fallback.OPEN_IN_BROWSER)
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.safeDrawingPadding().fillMaxSize()) {
            Controls(state, actions)
            val notice = plan.page.notice
            when {
                state.noticePending && notice != null ->
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                        Notice(notice, actions.acceptNotice)
                    }
                state.unsupported -> CantShow(null, emptyList(), actions)
                // A post fills the rest of the screen and scrolls inside (tester's report, 2026-12-02).
                post ->
                    Column(Modifier.weight(1f)) {
                        state.cantShow?.let { CantShow(it.kind, it.fallbacks - inRow, actions) }
                        PlayerView(web, Modifier.fillMaxSize())
                    }
                else ->
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                        Player(plan, web)
                        state.cantShow?.let { CantShow(it.kind, it.fallbacks - inRow, actions) }
                    }
            }
        }
    }
}

/** A video: full width, at most 3/4 of the window's height, with nothing of MeTime's over it. */
@Composable
private fun Player(
    plan: ViewerPlan.Embedded,
    web: EmbedWebView,
) {
    val ratio = plan.page.aspectRatio ?: WIDE
    // Fits the screen: at most 3/4 of the window's height, so more than half of it is always
    // visible when it starts (YouTube autoplay rule), and at least 200 × 200 dp (YouTube RMF).
    val window = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val maxHeight = with(density) { (window.height * VIEWPORT_SHARE).toDp() }
        val height = (maxWidth / ratio).coerceAtMost(maxHeight).coerceAtLeast(MIN_PLAYER_DP.dp)
        val width = (height * ratio).coerceAtMost(maxWidth).coerceAtLeast(MIN_PLAYER_DP.dp.coerceAtMost(maxWidth))
        PlayerView(web, Modifier.size(width, height))
    }
}

@Composable
private fun PlayerView(
    web: EmbedWebView,
    modifier: Modifier,
) {
    AndroidView(
        factory = { web.view },
        modifier = modifier.background(Color.Black).testTag("viewer_player"),
    )
}

/** FR-026: before the first video, said once; shown in the player's place, never over it. */
@Composable
internal fun Notice(
    notice: EmbedNotice,
    onContinue: () -> Unit,
) {
    val context = LocalContext.current
    Column(
        Modifier.padding(Tokens.Spacing.m).testTag("viewer_notice"),
        verticalArrangement = Arrangement.spacedBy(Tokens.Spacing.s),
    ) {
        Text(stringResource(R.string.embed_notice_title, notice.service), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.embed_notice_body, notice.service), style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = {
            Browsers.open(context, android.net.Uri.parse(notice.termsUrl))
        }, modifier = Modifier.testTag("notice_terms")) {
            Text(stringResource(R.string.embed_notice_terms, notice.service))
        }
        TextButton(onClick = {
            Browsers.open(context, android.net.Uri.parse(notice.privacyUrl))
        }, modifier = Modifier.testTag("notice_privacy")) {
            Text(stringResource(R.string.embed_notice_privacy))
        }
        Button(onClick = onContinue, modifier = Modifier.testTag("notice_continue")) {
            Text(stringResource(R.string.embed_notice_continue))
        }
    }
}

/** FR-007: what went wrong in plain words, then the fallbacks in the core's order. */
@Composable
internal fun CantShow(
    kind: PlayerErrorKind?,
    fallbacks: List<Fallback>,
    actions: EmbedViewerActions,
) {
    Column(
        Modifier.padding(Tokens.Spacing.m).testTag("viewer_cant_show"),
        verticalArrangement = Arrangement.spacedBy(Tokens.Spacing.s),
    ) {
        Text(
            stringResource(
                when (kind) {
                    PlayerErrorKind.NETWORK -> R.string.viewer_offline
                    else -> R.string.viewer_cant_show
                },
            ),
            style = MaterialTheme.typography.bodyLarge,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Tokens.Spacing.s)) {
            for (fallback in fallbacks) FallbackButton(fallback, actions)
        }
    }
}

@Composable
private fun FallbackButton(
    fallback: Fallback,
    actions: EmbedViewerActions,
) {
    when (fallback) {
        Fallback.TRY_AGAIN -> Button(onClick = actions.tryAgain) { Text(stringResource(R.string.viewer_try_again)) }
        Fallback.OPEN_IN_APP_BROWSER ->
            Button(onClick = actions.openInAppBrowser, modifier = Modifier.testTag("viewer_open_in_app_browser")) {
                Text(stringResource(R.string.viewer_open_in_app_browser))
            }
        Fallback.OPEN_IN_APP ->
            actions.appName?.let { name ->
                OutlinedButton(onClick = actions.openInApp) { Text(stringResource(R.string.open_in_app, name)) }
            }
        Fallback.OPEN_IN_BROWSER ->
            OutlinedButton(onClick = actions.openInBrowser) { Text(stringResource(R.string.viewer_open_in_browser)) }
    }
}

/**
 * MeTime's own actions in one row at the top, above the player and never over it: close, then
 * "Mark as finished", "Open in <app>" (a clearly labelled action of the source's, YouTube Developer Policies
 * III.C.2) and "Open in browser". The row scrolls sideways on a narrow screen.
 */
@Composable
internal fun Controls(
    state: EmbedViewerState,
    actions: EmbedViewerActions,
) {
    Column {
        Row(Modifier.fillMaxWidth().testTag("viewer_controls"), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = actions.close, modifier = Modifier.testTag("viewer_close")) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.viewer_close))
            }
            Row(
                Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState())
                    .padding(end = Tokens.Spacing.m),
                horizontalArrangement = Arrangement.spacedBy(Tokens.Spacing.s),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state.finished) {
                    Box(Modifier.padding(Tokens.Spacing.s).testTag("viewer_finished")) {
                        Text(stringResource(R.string.viewer_finished), style = MaterialTheme.typography.labelLarge)
                    }
                } else {
                    OutlinedButton(
                        onClick = actions.markFinished,
                        modifier = Modifier.testTag("viewer_mark_finished"),
                    ) {
                        Text(stringResource(R.string.mark_finished))
                    }
                }
                actions.appName?.let { name ->
                    OutlinedButton(onClick = actions.openInApp, modifier = Modifier.testTag("viewer_open_in_app")) {
                        Text(stringResource(R.string.open_in_app, name))
                    }
                }
                OutlinedButton(onClick = actions.openInBrowser, modifier = Modifier.testTag("viewer_open_in_browser")) {
                    Text(stringResource(R.string.viewer_open_in_browser))
                }
            }
        }
        if (state.markFailed) {
            Text(
                stringResource(R.string.mark_failed),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = Tokens.Spacing.m).testTag("viewer_mark_failed"),
            )
        }
    }
}

private const val WIDE = 16f / 9f
private const val MIN_PLAYER_DP = 200
private const val VIEWPORT_SHARE = 0.75f
