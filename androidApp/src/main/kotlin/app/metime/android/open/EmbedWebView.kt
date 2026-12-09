package app.metime.android.open

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import app.metime.core.open.EmbedPage

/**
 * The embed viewer's web view (contracts/embed-bridge.md). It loads only the page the core built,
 * with the page's base address as its origin (the app identification YouTube requires, research
 * R4). Messages come through one listener limited to that origin and the main frame; any page the
 * player or post tries to open is handed on, never loaded here; subframes and what they load are
 * never filtered (research R11). No file or content access.
 */
@SuppressLint("SetJavaScriptEnabled") // The page and the player need script; the page is MeTime's own.
internal class EmbedWebView(
    context: Context,
    private val page: EmbedPage,
    /** A message from the page's main frame. */
    private val onMessage: (String) -> Unit,
    /** A page the embed tried to open (a link, the logo, a new window). */
    private val onLeave: (Uri) -> Unit,
    /** The player went full screen ([view] non-null) or back. */
    private val onFullScreen: (View?) -> Unit,
) {
    val view = WebView(context)

    /** A viewer that keeps nothing (Facebook) runs in its own profile, deleted when it closes. */
    private val throwaway = !page.keepsCookies && ThrowawayProfile.supported

    /** False when this device's WebView can't limit messages to the page (then nothing is loaded). */
    val supported = WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)

    init {
        // First: a profile must be set before the view is used.
        if (throwaway) ThrowawayProfile.attach(view)
        // Compose sizes the view, but WebView reads "wrap content" (AndroidView's default) as "size the
        // page to its content": the page's 100% height becomes 0 and the player is drawn 0 high.
        view.layoutParams =
            android.view.ViewGroup.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            )
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mediaPlaybackRequiresUserGesture = false // Playback starts only when MeTime asks, once on screen.
            setSupportMultipleWindows(false) // New windows become navigations, which are handed on.
        }
        // The player's own cookies stay as its source sets them (research R11); the post viewer keeps none.
        // Accepting cookies is set per cookie manager, so only the throwaway profile's covers just this view.
        val keepsCookies = page.keepsCookies
        val cookies = if (throwaway) ThrowawayProfile.cookies() else CookieManager.getInstance()
        cookies.setAcceptCookie(keepsCookies)
        cookies.setAcceptThirdPartyCookies(view, keepsCookies)
        view.webViewClient = Client()
        view.webChromeClient = Chrome()
        if (supported) {
            WebViewCompat.addWebMessageListener(
                view,
                CHANNEL,
                setOf(page.baseUrl),
            ) { _, message, origin, isMainFrame, _ ->
                val text = message.data
                if (isMainFrame && origin.toString().trimEnd('/') == page.baseUrl && text != null) onMessage(text)
            }
        }
    }

    fun load(html: String) {
        if (supported) view.loadDataWithBaseURL(page.baseUrl, html, "text/html", "utf-8", null)
    }

    /** Runs one of the page's `metimePlayer` commands (contracts/embed-bridge.md). */
    fun command(name: String) {
        if (name in COMMANDS) view.evaluateJavascript("window.metimePlayer && window.metimePlayer.$name();", null)
    }

    fun destroy() {
        view.loadUrl("about:blank")
        view.destroy()
        if (throwaway) {
            // A profile can't be deleted while its view is still being torn down: try once that's done.
            view.post { ThrowawayProfile.delete() }
            ThrowawayProfile.delete()
        }
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(
            view: WebView,
            request: WebResourceRequest,
        ): Boolean {
            if (!request.isForMainFrame) return false // Never filter the player's own frames (R11).
            val url = request.url
            // Another app's link only on a tap: content mustn't open apps by itself (batch 3 review).
            if (url.scheme != "https" && url.scheme != "http" && !request.hasGesture()) return true
            if (url.toString().trimEnd('/') == page.baseUrl) return false
            onLeave(url)
            return true
        }
    }

    private var fullScreenExit: WebChromeClient.CustomViewCallback? = null

    /** Back while in full screen: the player is told, then hides its view (onHideCustomView). */
    fun exitFullScreen() {
        val exit = fullScreenExit
        exit?.onCustomViewHidden()
        fullScreenExit = null
        onFullScreen(null) // Also when the player doesn't call back.
    }

    private inner class Chrome : WebChromeClient() {
        override fun onShowCustomView(
            view: View,
            callback: CustomViewCallback,
        ) {
            fullScreenExit = callback
            onFullScreen(view)
        }

        override fun onHideCustomView() {
            fullScreenExit = null
            onFullScreen(null)
        }
    }

    private companion object {
        const val CHANNEL = "metime"
        val COMMANDS = setOf("play", "pause", "restart")
    }
}

/**
 * The profile for viewers that keep no site data (contracts/embed-bridge.md: Facebook "keeps none"):
 * its cookies, storage and cache are separate from the players' and are deleted with it. Where this
 * device's WebView has no profiles, [EmbedWebView] falls back to the shared one with cookies off,
 * and [delete] removes the post sites' storage instead.
 */
internal object ThrowawayProfile {
    private const val NAME = "metime-keeps-nothing"
    private val POST_ORIGINS = listOf("https://www.facebook.com", "https://m.facebook.com", "https://facebook.com")

    val supported: Boolean get() = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

    fun attach(view: WebView) {
        delete() // Whatever an earlier viewer left, if its deletion didn't go through.
        ProfileStore.getInstance().getOrCreateProfile(NAME)
        WebViewCompat.setProfile(view, NAME)
    }

    fun cookies(): CookieManager = ProfileStore.getInstance().getOrCreateProfile(NAME).cookieManager

    /** Deletes the profile and everything in it; also on Erase. */
    fun delete() {
        if (!supported) {
            POST_ORIGINS.forEach {
                android.webkit.WebStorage
                    .getInstance()
                    .deleteOrigin(it)
            }
            return
        }
        try {
            ProfileStore.getInstance().deleteProfile(NAME)
        } catch (_: IllegalStateException) {
            // Still in use by a view being torn down: the next viewer or Erase deletes it.
        } catch (_: IllegalArgumentException) {
            // There is no such profile: nothing to delete.
        }
    }
}
