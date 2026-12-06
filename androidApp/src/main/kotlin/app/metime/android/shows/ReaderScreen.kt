package app.metime.android.shows

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.metime.android.R
import app.metime.android.open.Browsers
import app.metime.android.theme.Tokens
import app.metime.core.shows.EpisodePage
import app.metime.core.shows.ReadingSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * MeTime's reader for posts and show notes (feature 005 T087, research R10, FR-050, FR-051): the
 * core's sanitised page in a web view with JavaScript off and no file or content access. A tapped
 * link opens in a Custom Tab; a summary-only post offers the full post on the web (scenario 3.3).
 * [session] is told when the reader is on screen, for the reading rules; a tab over it pauses it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(
    page: EpisodePage,
    /** Null for show notes: nothing is recorded, and there's no "summary" of a post. */
    session: ReadingSession?,
    onClose: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    // On screen, or covered (another app, a Custom Tab, the screen off): the reading follows.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { report(scope, session) { it.shown() } }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { report(scope, session) { it.hidden() } }
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(page.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = {
                        TextButton(onClick = onClose, modifier = Modifier.testTag("reader_done")) {
                            Text(stringResource(R.string.reader_done))
                        }
                    },
                    actions = {
                        page.webUrl?.let { web ->
                            val context = androidx.compose.ui.platform.LocalContext.current
                            IconButton(
                                onClick = { openLink(context, Uri.parse(web)) },
                                Modifier.testTag("reader_open_browser"),
                            ) {
                                Icon(Icons.Outlined.OpenInBrowser, stringResource(R.string.episode_open_browser))
                            }
                        }
                    },
                )
            },
            modifier = Modifier.testTag("reader"),
        ) { padding ->
            Column(Modifier.padding(padding).fillMaxSize()) {
                val web = page.webUrl
                if (session != null && !page.isFull && web != null) SummaryBanner(web)
                ReaderWebView(page.html, Modifier.fillMaxSize().testTag("reader_web"))
            }
        }
    }
}

private fun report(
    scope: CoroutineScope,
    session: ReadingSession?,
    fact: suspend (ReadingSession) -> Unit,
) {
    session ?: return
    scope.launch {
        try {
            fact(session)
        } catch (e: CancellationException) {
            throw e // Not a library error: the caller went.
        } catch (e: IllegalStateException) {
            // The library closed meanwhile (a restart or an erase).
            Log.w(TAG, "Reading couldn't be recorded: ${e::class.simpleName}")
        }
    }
}

/** "This is a summary" with the way to the whole post (scenario 3.3). */
@Composable
private fun SummaryBanner(web: String) {
    val context = androidx.compose.ui.platform.LocalContext.current
    Row(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(Tokens.Spacing.m)
            .testTag("reader_summary"),
        horizontalArrangement = Arrangement.spacedBy(Tokens.Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.reader_summary), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        OutlinedButton(onClick = { openLink(context, Uri.parse(web)) }, Modifier.testTag("reader_summary_open")) {
            Text(stringResource(R.string.episode_open_browser))
        }
    }
}

/**
 * The locked web view: no script, no file or content access, no stored form data, nothing loaded
 * but the given page and its https pictures (the page's own CSP); every navigation is handed to the
 * browser instead.
 */
@SuppressLint("SetJavaScriptEnabled") // Set to false, explicitly.
@Composable
private fun ReaderWebView(
    html: String,
    modifier: Modifier,
) {
    AndroidView(
        factory = { context ->
            WebView(context).apply {
                settings.apply {
                    javaScriptEnabled = false
                    allowFileAccess = false
                    allowContentAccess = false
                    domStorageEnabled = false
                    databaseEnabled = false
                    setGeolocationEnabled(false)
                    javaScriptCanOpenWindowsAutomatically = false
                    setSupportMultipleWindows(false)
                    mediaPlaybackRequiresUserGesture = true
                    cacheMode = WebSettings.LOAD_NO_CACHE
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                }
                isLongClickable = true
                webViewClient =
                    object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView,
                            request: WebResourceRequest,
                        ): Boolean {
                            val url = request.url
                            if (request.hasGesture() &&
                                url.scheme?.lowercase() in LINK_SCHEMES
                            ) {
                                openLink(view.context, url)
                            }
                            return true // The page itself is the only thing this view loads.
                        }

                        /** The page's renderer stopped (a crash, low memory): this view goes, not MeTime. */
                        override fun onRenderProcessGone(
                            view: WebView,
                            detail: android.webkit.RenderProcessGoneDetail,
                        ): Boolean {
                            Log.w(TAG, "Reader renderer gone")
                            (view.parent as? android.view.ViewGroup)?.removeView(view)
                            view.destroy()
                            return true
                        }
                    }
                loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
            }
        },
        onRelease = { it.destroy() },
        modifier = modifier,
    )
}

/** A web link in a Custom Tab in the user's browser; mail in the mail app. */
private fun openLink(
    context: Context,
    uri: Uri,
) {
    if (uri.scheme.equals("mailto", ignoreCase = true)) {
        try {
            context.startActivity(Intent(Intent.ACTION_SENDTO, uri))
        } catch (e: android.content.ActivityNotFoundException) {
            Log.i(TAG, "No mail app: ${e::class.simpleName}")
        }
        return
    }
    val browser = Browsers.pick(context)
    if (browser == null) {
        Browsers.open(context, uri) // Says there's no browser.
        return
    }
    val tab = CustomTabsIntent.Builder().setShowTitle(true).build()
    tab.intent.setPackage(browser)
    try {
        tab.launchUrl(context, uri)
    } catch (e: android.content.ActivityNotFoundException) {
        Log.i(TAG, "No tab: ${e::class.simpleName}")
        Browsers.open(context, uri)
    }
}

private val LINK_SCHEMES = setOf("https", "http", "mailto")
private const val TAG = "MeTime"
