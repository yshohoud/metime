package app.metime.android.share

import android.os.Bundle
import android.util.Log
import android.view.accessibility.AccessibilityManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.core.app.ShareCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import app.metime.android.MeTimeApplication
import app.metime.android.lookup.LookupScheduler
import app.metime.android.playlists.PlaylistChooser
import app.metime.android.playlists.PlaylistDestination
import app.metime.android.playlists.TargetDestination
import app.metime.android.theme.MeTimeTheme
import app.metime.core.capture.CaptureFailure
import app.metime.core.capture.CaptureOutcome
import app.metime.core.capture.SharePayload
import app.metime.core.playlists.PlaylistTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * MeTime in the share sheet (FR-001, contracts/share-entry.md). Shows nothing of its own: it saves
 * through the core, confirms with a Toast and returns the user to the app they shared from. A share
 * that can't be saved shows a card that closes by itself (FR-006a).
 */
class ShareActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The save lives in a ViewModel, so a rotation or theme change mid-save or while the card
        // shows picks up where it was instead of leaving an invisible window (batch 3 review M4).
        val model = ViewModelProvider(this)[ShareViewModel::class.java]
        // Only application-wide values are captured: the save outlives this activity instance.
        val app = application as MeTimeApplication
        val shared = intent
        val reported = reportedApp()
        model.start { save(app, SharePayloadReader.read(app, shared).copy(reportedApp = reported)) }
        lifecycleScope.launch {
            val outcome = model.outcome()
            when (val message = ShareMessage.of(outcome)) {
                is ShareMessage.Brief -> {
                    val destination = playlistDestination(app, outcome)
                    if (destination != null) {
                        showSaved(getString(message.text), destination)
                        return@launch
                    }
                    if (model.markConfirmed()) {
                        Toast.makeText(applicationContext, message.text, Toast.LENGTH_SHORT).show()
                    }
                    finish()
                }
                is ShareMessage.Problem -> showProblem(getString(message.text), model)
            }
        }
    }

    /**
     * The sharing app as Android reports it (FR-027a, research.md R8): the referrer the system sets
     * for the sending app first, since the package an app names through `ShareCompat` is its own
     * claim (batch 6 review); that's the fallback. The core maps it and ignores MeTime itself (the
     * referrer when started from MeTime's own task); it's never logged (FR-027c).
     */
    private fun reportedApp(): String? =
        referrer
            ?.takeIf { it.scheme == "android-app" }
            ?.host
            ?.takeUnless { it == packageName || it.startsWith("$packageName.") }
            ?: ShareCompat.IntentReader(this).callingPackage

    /** Feature 006: where "Add to playlist" adds this share; null without playlists or a saved share. */
    private fun playlistDestination(
        app: MeTimeApplication,
        outcome: CaptureOutcome,
    ): PlaylistDestination? {
        val core = app.session.value.core
        if (!core.supportsPlaylists) return null
        return when (outcome) {
            is CaptureOutcome.Saved -> TargetDestination(core, PlaylistTarget.Item(outcome.itemId), resources)
            is CaptureOutcome.AlreadySaved -> TargetDestination(core, PlaylistTarget.Item(outcome.itemId), resources)
            CaptureOutcome.Queued -> core.capture.lastQueuedEntryId?.let { QueuedShareDestination(core, it, resources) }
            else -> null
        }
    }

    /**
     * Feature 006 (research R8): "Saved to Me Time" with "Add to playlist" for 4 seconds, or as long
     * as accessibility settings ask (FR-022); a touch stops the clock. After a choice it says so
     * briefly and returns to the app shared from (FR-021).
     */
    private fun showSaved(
        text: String,
        destination: PlaylistDestination,
    ) {
        val accessibility = getSystemService(AccessibilityManager::class.java)
        val timeout =
            accessibility
                ?.getRecommendedTimeoutMillis(
                    SAVED_MILLIS,
                    AccessibilityManager.FLAG_CONTENT_TEXT or AccessibilityManager.FLAG_CONTENT_CONTROLS,
                )?.toLong() ?: SAVED_MILLIS.toLong()
        val choosing = mutableStateOf(false)
        val timer =
            lifecycleScope.launch {
                delay(timeout)
                finish()
            }
        setContent {
            MeTimeTheme {
                if (choosing.value) {
                    PlaylistChooser(destination) { message ->
                        // The choice is reported from the library thread: the message and closing are the UI's.
                        runOnUiThread {
                            message?.let { Toast.makeText(applicationContext, it, Toast.LENGTH_SHORT).show() }
                            finish()
                        }
                    }
                } else {
                    ShareSavedCard(
                        message = text,
                        onAddToPlaylist = {
                            timer.cancel()
                            choosing.value = true
                        },
                        onTouched = { timer.cancel() },
                        onDismiss = ::finish,
                    )
                }
            }
        }
    }

    private suspend fun showProblem(
        text: String,
        model: ShareViewModel,
    ) {
        val accessibility = getSystemService(AccessibilityManager::class.java)
        val full =
            accessibility
                ?.getRecommendedTimeoutMillis(PROBLEM_MILLIS, AccessibilityManager.FLAG_CONTENT_TEXT)
                ?.toLong() ?: PROBLEM_MILLIS.toLong()
        // After a recreation the card stays only for the time it had left.
        val timeout = model.remainingProblemMillis(full)
        setContent {
            MeTimeTheme {
                ShareFailureCard(message = text, onDismiss = ::finish)
            }
        }
        // On the activity's own (real-time) clock, not the composition's frame clock.
        delay(timeout)
        finish()
    }

    private companion object {
        const val TAG = "MeTime"
        const val PROBLEM_MILLIS = 6_000
        const val SAVED_MILLIS = 4_000
    }
}

/**
 * Saves the share. An unexpected error becomes a visible "not saved" message rather than a
 * crash (Constitution XI); the share may still be safe in the inbox, applied at the next start.
 */
@Suppress("TooGenericExceptionCaught")
private suspend fun save(
    app: MeTimeApplication,
    payload: SharePayload,
): CaptureOutcome =
    try {
        app.session.value.core.capture
            .capture(payload)
            .also { outcome ->
                if (outcome is CaptureOutcome.Saved ||
                    outcome is CaptureOutcome.AlreadySaved ||
                    outcome == CaptureOutcome.Queued
                ) {
                    LookupScheduler.now(app, afterShare = true)
                    // Every save from a share, through the shortcut or not, ranks "Save to MeTime Library"
                    // higher in the share sheet's top row (on the device only, nothing is sent).
                    ShareShortcut.reportUsed(app)
                }
            }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Log.e("MeTime", "Saving a share failed: ${error::class.simpleName}")
        CaptureOutcome.Failed(CaptureFailure.STORAGE_ERROR)
    }
