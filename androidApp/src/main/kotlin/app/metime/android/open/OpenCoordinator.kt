package app.metime.android.open

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Resources
import android.util.Log
import app.metime.android.R
import app.metime.core.AppCore
import app.metime.core.capture.CaptureFailure
import app.metime.core.open.ExternalApp
import app.metime.core.open.NotOpenableReason
import app.metime.core.open.OpenResult
import app.metime.core.open.ViewerPlan
import app.metime.core.open.ViewingSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference

/** Something to tell the user after a tap that didn't open a viewer. */
sealed interface OpenMessage {
    data class NotOpenable(
        val reason: NotOpenableReason,
    ) : OpenMessage

    data class Failed(
        val reason: CaptureFailure,
    ) : OpenMessage

    /** No browser on the device. */
    data object NoBrowser : OpenMessage
}

/**
 * Opens items (contracts/open-api.md): asks the core how, shows the viewer, and reports to the
 * item's session when the viewer is shown, hidden and closed. Lives as long as the app session, so
 * a custom tab survives the activity being recreated. Everything here runs on the main thread;
 * reports take their time when the event happens and queue to the core in that order.
 */
@Suppress("TooManyFunctions") // Feature 004's opener plus feature 006's queued open and hooks, each small.
class OpenCoordinator(
    private val context: Context,
    private val core: AppCore,
    private val scope: CoroutineScope,
    private val apps: ExternalApps,
    private val browser: CustomTabsBrowser,
) {
    private val message = MutableStateFlow<OpenMessage?>(null)

    /** The latest message to show; cleared with [dismissMessage]. */
    val messages: StateFlow<OpenMessage?> = message.asStateFlow()

    /** The session whose viewer is showing. */
    private var current: ViewingSession? = null

    /** The session the embed viewer shows (it fetches it when it starts). */
    var embedSession: ViewingSession? = null
        private set

    /** True between a tap and its viewer appearing, so a double tap opens one viewer. */
    private var opening = false

    /** Whether the browser reports the tab shown and hidden; until it does, the screen is watched. */
    private var tabReports = false

    /** Feature 005: a show's card opens its screen. */
    var onShow: ((String) -> Unit)? = null

    /** Feature 006: an item went to its source's app, so a playlist waits for Next (FR-041). */
    var onHandedOff: ((itemId: String) -> Unit)? = null

    /**
     * Feature 006: an item couldn't be opened or shown; true when a playlist took it (passing over
     * it with its own message, FR-046), so the opener's message isn't shown too.
     */
    var onFailed: ((itemId: String) -> Boolean)? = null

    private fun say(
        itemId: String,
        problem: OpenMessage,
    ) {
        if (onFailed?.invoke(itemId) != true) message.value = problem
    }

    /** Feature 006: menu items the custom tab adds ("Next in playlist" while a playlist plays). */
    var tabItems: () -> List<Pair<String, android.app.PendingIntent>> = { emptyList() }

    /** Feature 006: a playlist's open asked for while another viewer is still closing; opened when free. */
    private var queued: Pair<WeakReference<Activity>, String>? = null

    fun dismissMessage() {
        message.value = null
    }

    /**
     * A playlist opens [itemId] (feature 006): now, or as soon as the viewer still showing the entry
     * before has closed (the embed viewer finishes as the playlist moves on).
     */
    fun openWhenFree(
        activity: Activity,
        itemId: String,
    ) {
        // The embed viewer already shows it (Previous's restart): the viewer starts it again itself.
        if (embedSession?.itemId == itemId) return
        if (opening || current != null) {
            queued = WeakReference(activity) to itemId
            return
        }
        open(activity, itemId)
    }

    /** A playlist's open that hasn't started yet is dropped (the playlist stopped or moved on). */
    fun dropQueued() {
        queued = null
    }

    private fun openQueued() {
        if (opening || current != null) return
        val (from, itemId) = queued ?: return
        queued = null
        from.get()?.takeUnless { it.isFinishing || it.isDestroyed }?.let { open(it, itemId) }
    }

    /** The user tapped [itemId]'s card (FR-001). */
    fun open(
        activity: Activity,
        itemId: String,
    ) {
        if (opening || current != null) return
        opening = true
        val from = WeakReference(activity)
        scope.launch(Dispatchers.Main.immediate) {
            try {
                when (val result = core.opener.open(itemId, core.nowMillis())) {
                    is OpenResult.Opened -> show(from, result.session)
                    is OpenResult.Reopened -> show(from, result.session)
                    is OpenResult.NotOpenable -> say(itemId, OpenMessage.NotOpenable(result.reason))
                    is OpenResult.Failed -> say(itemId, OpenMessage.Failed(result.reason))
                    OpenResult.NotFound -> Unit // Deleted meanwhile; the card is already gone.
                    is OpenResult.Show -> onShow?.invoke(result.itemId) // Its screen, not a viewer (feature 005).
                }
            } finally {
                opening = false
                openQueued()
            }
        }
    }

    /** The embed viewer showing [session] closed. A viewer left from another session changes nothing. */
    fun embedClosed(session: ViewingSession) {
        if (embedSession !== session) return
        embedSession = null
        returned()
    }

    /** MeTime is back on screen: the viewer that covered it has closed. */
    fun returned() {
        if (embedSession != null) return // The embed viewer reports its own visibility and close.
        val session = current ?: return
        current = null
        stopWatchingScreen()
        browser.release()
        report { session.close(it) }
        openQueued()
    }

    /** The app session is ending (restart, erase): let go of the browser. */
    fun shutdown() {
        stopWatchingScreen()
        browser.release()
        current = null
        embedSession = null
        queued = null
    }

    private fun show(
        from: WeakReference<Activity>,
        session: ViewingSession,
    ) {
        val activity = from.get()?.takeUnless { it.isFinishing || it.isDestroyed }
        if (activity != null && core.settings.current.value.openInSourceApp && openInSourceApp(activity, session)) {
            return
        }
        if (session.plan is ViewerPlan.Embedded && activity != null) {
            current = session
            embedSession = session
            activity.startActivity(EmbedViewerActivity.intent(activity))
            return
        }
        val (url, app) =
            when (val plan = session.plan) {
                is ViewerPlan.InAppBrowser -> plan.url to plan.app
                is ViewerPlan.Embedded -> plan.url to plan.app
                is ViewerPlan.NotOpenable -> null to null
            }
        if (url == null || activity == null) {
            report { session.close(it) } // Opened but never shown: nothing stays open, and the tap says so.
            say(session.itemId, OpenMessage.Failed(CaptureFailure.STORAGE_ERROR))
            return
        }
        tabReports = false
        val launched =
            browser.launch(activity, url, appItem(activity.resources, app, session), extraItems = tabItems()) { shown ->
                tabReports = true
                report { if (shown) session.shown(it) else session.hidden(it) }
            }
        if (launched == CustomTabsBrowser.Launched.NONE) {
            browser.release()
            report { session.close(it) }
            say(session.itemId, OpenMessage.NoBrowser)
            return
        }
        current = session
        watchScreen(session)
        report { session.shown(it) }
        Log.i(TAG, "Viewer shown: ${launched.name}")
    }

    /**
     * Locking the screen stops the clock (FR-004, "Very long viewing"). When the browser doesn't
     * report the tab shown and hidden (a plain browser, or before its service connects), unlocking
     * starts it again; otherwise the tab's own reports do.
     */
    private val screen =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context,
                intent: Intent,
            ) {
                val session = current ?: return
                when (intent.action) {
                    Intent.ACTION_SCREEN_OFF -> report { session.hidden(it) }
                    Intent.ACTION_USER_PRESENT -> if (!tabReports) report { session.shown(it) }
                }
            }
        }

    private var watching = false

    private fun watchScreen(session: ViewingSession) {
        if (watching || current !== session) return
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(Intent.ACTION_USER_PRESENT) }
        context.registerReceiver(screen, filter)
        watching = true
    }

    private fun stopWatchingScreen() {
        if (!watching) return
        context.unregisterReceiver(screen)
        watching = false
    }

    /**
     * "Open items in their apps" is on (FR-055): the item opens in its source app, at the player's
     * place where the app takes one, and its session closes at once (MeTime can't see time spent in
     * another app). False, so it opens in MeTime as usual, when the item has no app, the app isn't
     * installed, or it wouldn't open.
     */
    private fun openInSourceApp(
        activity: Activity,
        session: ViewingSession,
    ): Boolean {
        val app =
            when (val plan = session.plan) {
                is ViewerPlan.InAppBrowser -> plan.app
                is ViewerPlan.Embedded -> plan.app
                is ViewerPlan.NotOpenable -> null
            } ?: return false
        val pkg = apps.installedPackage(app) ?: return false
        val address = session.appAddress() ?: return false
        if (!apps.open(activity, pkg, address)) return false
        report { session.close(it) }
        onHandedOff?.invoke(session.itemId)
        Log.i(TAG, "Opened in the source app")
        return true
    }

    /** Reports [call] with the time it happened, queued to the core in the order of events. */
    private fun report(call: suspend (Long) -> Unit) {
        val at = core.nowMillis()
        scope.launch(Dispatchers.Main.immediate) { call(at) }
    }

    private fun appItem(
        res: Resources,
        app: ExternalApp?,
        session: ViewingSession,
    ): CustomTabsBrowser.AppItem? {
        app ?: return null
        val pkg = apps.installedPackage(app) ?: return null
        val address = session.appAddress() ?: return null
        return CustomTabsBrowser.AppItem(res.getString(R.string.open_in_app, app.name), pkg, address)
    }

    private companion object {
        const val TAG = "MeTime"
    }
}
