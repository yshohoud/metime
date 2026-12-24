package app.metime.android.library

import androidx.activity.compose.LocalActivity
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.metime.android.R
import app.metime.android.open.OpenMessage
import app.metime.android.shell.AppSession
import app.metime.core.capture.CaptureFailure
import app.metime.core.feed.ChangeResult
import app.metime.core.feed.FeedItem
import app.metime.core.library.model.ItemKind
import app.metime.core.open.NotOpenableReason
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

/** Feature 004: a tap opens the item in its viewer (FR-001); null when this session can't open items. */
@Composable
internal fun rememberOpen(session: AppSession): ((FeedItem) -> Unit)? {
    val opening = session.opening ?: return null
    val activity = LocalActivity.current ?: return null
    // Coming back to MeTime means the viewer that covered it has closed (research R2).
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { opening.returned() }
    return { item ->
        // Feature 007: an album opens its own screen, with its tracks.
        if (item.kind == ItemKind.Album) session.albumRoute.value = item.id else opening.open(activity, item.id)
    }
}

/** Feature 004 FR-040: Mark as finished / not finished from the card's menu; a failure is said. */
@Composable
internal fun rememberMarkFinished(
    session: AppSession,
    snackbars: SnackbarHostState,
): (FeedItem, Boolean) -> Unit {
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    return { item, finished ->
        scope.launch {
            val result =
                try {
                    val items = session.core.items
                    if (finished) items.markFinished(item.id) else items.markNotFinished(item.id)
                } catch (_: IllegalStateException) {
                    ChangeResult.Failed(CaptureFailure.STORAGE_ERROR) // The library closed meanwhile.
                }
            if (result is ChangeResult.Failed) snackbars.showSnackbar(res.getString(R.string.mark_failed))
        }
    }
}

/** Says why a tap didn't open a viewer (FR-003, FR-007, Constitution XI). */
@Composable
internal fun OpenMessages(
    session: AppSession,
    snackbars: SnackbarHostState,
) {
    val opening = session.opening ?: return
    val res = LocalResources.current
    // Shown from a scope that outlives the message: clearing it mustn't cancel the snackbar (review H1).
    LaunchedEffect(opening) {
        opening.messages.filterNotNull().collect { shown ->
            opening.dismissMessage()
            launch { snackbars.showSnackbar(res.getString(text(shown))) }
        }
    }
}

private fun text(message: OpenMessage): Int =
    when (message) {
        is OpenMessage.NotOpenable ->
            when (message.reason) {
                NotOpenableReason.NOT_A_WEB_ADDRESS -> R.string.open_not_web_address
                NotOpenableReason.LOCAL_FILE_NOT_SUPPORTED_YET -> R.string.open_local_not_yet
                NotOpenableReason.UNAVAILABLE -> R.string.unavailable_title
            }
        is OpenMessage.Failed ->
            if (message.reason == CaptureFailure.OUT_OF_SPACE) R.string.open_out_of_space else R.string.open_failed
        OpenMessage.NoBrowser -> R.string.open_no_browser
    }
