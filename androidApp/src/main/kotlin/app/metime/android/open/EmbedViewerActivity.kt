package app.metime.android.open

import android.content.Intent
import android.content.pm.ActivityInfo
import android.database.sqlite.SQLiteException
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import app.metime.android.BuildVariantHooks
import app.metime.android.MeTimeApplication
import app.metime.android.R
import app.metime.android.playlists.PlaylistBar
import app.metime.android.shell.AppSession
import app.metime.android.theme.MeTimeTheme
import app.metime.core.feed.ChangeResult
import app.metime.core.open.LinkTarget
import app.metime.core.open.ViewerPlan
import app.metime.core.open.ViewerUpdate
import app.metime.core.open.ViewingSession
import app.metime.core.playlists.PlayStep
import app.metime.core.playlists.PlaylistTarget
import kotlinx.coroutines.launch
import java.io.IOException
import kotlin.time.Instant

/**
 * The embed viewer (feature 004 US2, contracts/embed-bridge.md): the page the core built, full
 * width, with MeTime's controls below it and never over it (YouTube terms, research R11). Shown
 * for the session the coordinator just opened. Playback starts only once the viewer is on screen;
 * leaving the foreground pauses it and coming back doesn't resume it (FR-024).
 */
class EmbedViewerActivity : ComponentActivity() {
    private var web: EmbedWebView? = null
    private var session: ViewingSession? = null

    /** The coordinator that opened this viewer; a later app session's isn't told about it. */
    private var opener: OpenCoordinator? = null
    private val state = EmbedViewerState()
    private val fullScreen = mutableStateOf<View?>(null)
    private var started = false

    /**
     * A page whose player can't be paused (Facebook's plugin: no player API) is unloaded when the app
     * leaves the foreground, so it can't keep playing (FR-024), and loaded again on return.
     */
    private var unloadedOnStop = false

    /** MeTime's in-app browser opened from this viewer (a post to sign in for, a link in a post). */
    private val tabs by lazy { CustomTabsBrowser(applicationContext) }
    private var tabOpen = false

    /** The tab over the viewer has sent a shown/hidden report: from then on its reports count the time. */
    private var tabReported = false

    /** Which tab the callbacks are for: a closed tab's late reports are ignored (batch 4 re-review). */
    private var tabToken = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as MeTimeApplication
        val opening = app.session.value.opening
        val current = opening?.embedSession
        val plan = current?.plan as? ViewerPlan.Embedded
        if (current == null || plan == null) {
            finish()
            return
        }
        // No usable WebView on this device: the item opens in a browser instead (batch 3 review).
        if (androidx.webkit.WebViewCompat.getCurrentWebViewPackage(this) == null) {
            Browsers.open(this, Uri.parse(plan.url))
            opening.embedClosed(current)
            finish()
            return
        }
        session = current
        this.opener = opening
        val core = app.session.value.core
        state.noticePending = plan.page.notice != null && core.settings.current.value.youtubeNoticeAcceptedAt == null
        val webView =
            EmbedWebView(this, plan.page, ::onMessage, { leave(it, plan) }) { view -> showFullScreen(view) }
        web = webView
        if (!state.noticePending) load(webView, plan.page.html)
        lifecycle.addObserver(Visibility())
        followPlaylist(app.session.value, current.itemId)
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    // Leaving full screen is the player's: tell it, and it calls back to hide the view.
                    if (fullScreen.value != null) webView.exitFullScreen() else finish()
                }
            },
        )
        val appSession = app.session.value
        setContent {
            MeTimeTheme {
                androidx.compose.foundation.layout.Column {
                    androidx.compose.foundation.layout.Box(
                        androidx.compose.ui.Modifier
                            .weight(1f),
                    ) {
                        EmbedViewerScreen(
                            plan = plan,
                            web = webView,
                            state = state,
                            fullScreen = fullScreen.value,
                            actions = actions(plan, webView),
                        )
                    }
                    // Feature 006: the playlist playing, with Next (FR-043); not over a full-screen video.
                    if (fullScreen.value == null) {
                        PlaylistBar(
                            appSession,
                            onOpen = null,
                        )
                    }
                }
            }
        }
    }

    private fun actions(
        plan: ViewerPlan.Embedded,
        webView: EmbedWebView,
    ) = EmbedViewerActions(
        close = ::finish,
        acceptNotice = {
            lifecycleScope.launch {
                val core = (application as MeTimeApplication).session.value.core
                try {
                    core.settings.acceptYouTubeNotice(Instant.fromEpochMilliseconds(core.nowMillis()))
                } catch (e: SQLiteException) {
                    // Not saved: the notice shows again next time; the video plays now (batch 3 review).
                    Log.w(TAG, "The notice couldn't be saved: ${e::class.simpleName}")
                } catch (e: IOException) {
                    Log.w(TAG, "The notice couldn't be saved: ${e::class.simpleName}")
                } catch (e: IllegalStateException) {
                    Log.w(TAG, "The notice couldn't be saved: ${e::class.simpleName}") // The library closed.
                }
                state.noticePending = false
                load(webView, plan.page.html)
            }
        },
        openInApp = { openInApp(plan) },
        openInBrowser = { Browsers.open(this, Uri.parse(plan.url)) },
        openInAppBrowser = { openInAppBrowser(Uri.parse(plan.url)) },
        tryAgain = {
            state.cantShow = null
            val current = session
            lifecycleScope.launch {
                // From where the player was, never from the opening place (batch 3 review).
                load(webView, current?.reloadPage()?.html ?: plan.page.html)
            }
        },
        markFinished = {
            val current = session
            if (current != null) {
                lifecycleScope.launch {
                    when (current.markFinished(coreNow())) {
                        ChangeResult.Changed, ChangeResult.Unchanged -> state.finished = true
                        is ChangeResult.Failed -> state.markFailed = true
                        ChangeResult.NotFound -> Unit // Deleted meanwhile, or the app restarted.
                    }
                }
            }
        },
        appName = plan.app?.name,
    )

    private fun load(
        webView: EmbedWebView,
        html: String,
    ) {
        if (!webView.supported) {
            state.unsupported = true
            return
        }
        started = false
        webView.load(BuildVariantHooks.testEmbedHtml(html) ?: html)
    }

    private fun onMessage(json: String) {
        val current = session ?: return
        val at = coreNow()
        lifecycleScope.launch {
            when (val update = current.playerMessage(json, at)) {
                is ViewerUpdate.CantShow -> {
                    state.cantShow = update
                    // Feature 006: a playlist passes over what can't be shown (FR-046).
                    val appSession = (application as MeTimeApplication).session.value
                    val step =
                        appSession.core.playlistPlayback.state.value
                            ?.step
                    if (step == PlayStep.Watch(current.itemId)) {
                        appSession.playlistRunner?.failed(PlaylistTarget.Item(current.itemId))
                    }
                }
                ViewerUpdate.Finished -> {
                    state.finished = true
                    // Feature 006: a playlist moves on to its next entry (R6).
                    val target = PlaylistTarget.Item(current.itemId)
                    (application as MeTimeApplication).session.value.launch { playlistPlayback.itemEnded(target) }
                }
                // Start once, now that the viewer is on screen and the player fits it (YouTube RMF, R11).
                ViewerUpdate.Ready -> {
                    state.cantShow = null // Loaded after all (a slow connection, batch 4 review).
                    if (!started && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
                        started = true
                        web?.command("play")
                    }
                }
                ViewerUpdate.None -> Unit
            }
        }
    }

    /**
     * Feature 006: while this item is a playlist's entry, the viewer closes once the playlist moves
     * on (Next, the end, an entry after it), so the next entry opens over MeTime (R6).
     */
    private fun followPlaylist(
        appSession: AppSession,
        itemId: String,
    ) {
        val target = PlaylistTarget.Item(itemId)
        lifecycleScope.launch {
            var wasEntry = false
            var lastStart: Long? = null
            appSession.core.playlistPlayback.state.collect { live ->
                val step = live?.step
                val isEntry =
                    step == PlayStep.Watch(itemId) ||
                        step == PlayStep.OpenAndWait(target) ||
                        (step as? PlayStep.WaitingInBackground)?.target == target
                // Stopped (null) leaves the viewer open; moving to another entry or the end closes it.
                if (wasEntry && live != null && !isEntry) finish()
                // Started again while shown (Previous at the first entry, Play from here): from the start.
                val startedAgain = step is PlayStep.Watch && live.startId != lastStart
                if (wasEntry && isEntry && startedAgain) web?.command("restart")
                wasEntry = isEntry
                lastStart = live?.startId
            }
        }
    }

    /** A page the embed tried to open goes where its source wants links to go (research R11, FR-031). */
    private fun leave(
        uri: Uri,
        plan: ViewerPlan.Embedded,
    ) {
        if (uri.scheme != "https" && uri.scheme != "http") {
            // Other links (an app's own, a store's) go to the system, never cancelled (R11).
            try {
                startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
            } catch (_: android.content.ActivityNotFoundException) {
                Log.w(TAG, "No app for a link from the player")
            }
            return
        }
        when (plan.page.linkTarget) {
            LinkTarget.SOURCE_APP_OR_BROWSER -> {
                val apps = (application as MeTimeApplication).externalApps
                val pkg = plan.app?.let(apps::installedPackage)
                if (pkg == null || !apps.open(this, pkg, uri.toString())) Browsers.open(this, uri)
            }
            LinkTarget.IN_APP_BROWSER -> openInAppBrowser(uri)
        }
    }

    /**
     * MeTime's in-app browser (a custom tab) over the viewer, for links in a post and for posts
     * Facebook won't embed; the user can sign in there (FR-031, FR-032). Time keeps counting while
     * it's open, as it's still this opening.
     */
    private fun openInAppBrowser(uri: Uri) {
        val current = session ?: return
        val plan = current.plan as? ViewerPlan.Embedded
        val app = plan?.app
        val apps = (application as MeTimeApplication).externalApps
        // "Open in <app>" only for the app's own pages, never for a link to another site.
        val item =
            app?.takeIf { it.claims(uri.toString()) }?.let { apps.installedPackage(it) }?.let { pkg ->
                CustomTabsBrowser.AppItem(
                    getString(R.string.open_in_app, app.name),
                    pkg,
                    app.addressFor(uri.toString(), null),
                )
            }
        // The same in-app browser as the Library's: pinned to a browser (never an app that claims the
        // link, FR-002), with "Open in <app>", and its own shown/hidden reports for this opening.
        tabOpen = true
        tabReported = false
        val token = ++tabToken
        val launched =
            tabs.launch(this, uri.toString(), item) { shown ->
                if (!tabOpen || token != tabToken) return@launch
                tabReported = true
                val at = coreNow()
                lifecycleScope.launch { if (shown) current.shown(at) else current.hidden(at) }
            }
        // A plain browser sends no reports: the viewer's own stop and start count the time then.
        if (launched != CustomTabsBrowser.Launched.CUSTOM_TAB) tabOpen = false
    }

    private fun openInApp(plan: ViewerPlan.Embedded) {
        val app = plan.app ?: return
        val address = session?.appAddress() ?: plan.url
        val apps = (application as MeTimeApplication).externalApps
        val pkg = apps.installedPackage(app)
        // FR-025: the app when installed, otherwise its site in the device's browser.
        if (pkg == null || !apps.open(this, pkg, address)) Browsers.open(this, Uri.parse(address))
    }

    private fun showFullScreen(view: View?) {
        fullScreen.value = view
        val insets = WindowCompat.getInsetsController(window, window.decorView)
        if (view != null) {
            insets.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            insets.hide(WindowInsetsCompat.Type.systemBars())
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
        } else {
            insets.show(WindowInsetsCompat.Type.systemBars())
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    private fun coreNow(): Long =
        (application as MeTimeApplication)
            .session.value.core
            .nowMillis()

    /** On screen or not: the session's clock, and pausing when the app leaves the foreground (FR-024). */
    private inner class Visibility : DefaultLifecycleObserver {
        override fun onStart(owner: LifecycleOwner) {
            web?.view?.onResume()
            val current = session
            if (unloadedOnStop) {
                unloadedOnStop = false
                val webView = web
                val page = (current?.plan as? ViewerPlan.Embedded)?.page
                if (webView != null && page != null) load(webView, page.html)
            }
            if (tabOpen) {
                tabOpen = false // Back from MeTime's browser.
                tabs.release()
            }
            current ?: return
            val at = coreNow()
            lifecycleScope.launch { current.shown(at) }
        }

        override fun onStop(owner: LifecycleOwner) {
            web?.command("pause")
            val plan = session?.plan as? ViewerPlan.Embedded
            if (plan != null && !plan.tracksPlayback && !isFinishing) {
                web?.view?.loadUrl("about:blank")
                unloadedOnStop = true
            }
            web?.view?.onPause()
            // MeTime's browser over the viewer is still this opening: its own reports count the time. Until
            // it sends one (some browsers never do), the viewer's stop counts as hidden (review).
            if (tabOpen && tabReported) return
            val current = session ?: return
            val at = coreNow()
            lifecycleScope.launch { current.hidden(at) }
        }
    }

    /** Closing reports at once, before the Library is back, so the next tap opens afresh. */
    override fun onPause() {
        super.onPause()
        if (isFinishing) closeSession()
    }

    override fun onDestroy() {
        tabOpen = false
        tabs.release()
        web?.destroy()
        web = null
        if (isFinishing) closeSession()
        super.onDestroy()
    }

    private fun closeSession() {
        val closing = session ?: return
        session = null
        opener?.embedClosed(closing)
    }

    internal companion object {
        private const val TAG = "MeTime"

        fun intent(from: android.content.Context) = Intent(from, EmbedViewerActivity::class.java)
    }
}
