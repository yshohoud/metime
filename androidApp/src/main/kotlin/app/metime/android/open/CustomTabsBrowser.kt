package app.metime.android.open

import android.app.Activity
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.browser.customtabs.CustomTabsCallback
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent
import androidx.browser.customtabs.CustomTabsService
import androidx.browser.customtabs.CustomTabsServiceConnection
import androidx.browser.customtabs.CustomTabsSession

/**
 * The platform's in-app browser: Custom Tabs (FR-011, research R2). The default browser's custom
 * tab has its own "Open in <browser>" menu item (FR-006); MeTime adds "Open in <app>" (FR-012) and
 * listens for the tab being shown and hidden to measure time spent. Nothing is warmed up or
 * prefetched (FR-050): the service is bound only after the user taps, and `warmup`/`mayLaunchUrl`
 * are never called. The tab launches at once with a pending session, attached when the service
 * connects, so binding never delays it (SC-001).
 */
class CustomTabsBrowser(
    private val context: Context,
) {
    /** What the tab reports while it's open. androidx delivers these on the main thread. */
    fun interface Visibility {
        fun changed(shown: Boolean)
    }

    /** "Open in <app>" for the tab's menu. */
    class AppItem(
        val label: String,
        val pkg: String,
        val address: String,
    )

    enum class Launched {
        /** In a custom tab; `Visibility` reports shown and hidden if the browser sends them. */
        CUSTOM_TAB,

        /** No browser supports Custom Tabs: the page opened in a browser (a platform limit). */
        DEFAULT_BROWSER,

        /** No browser at all. */
        NONE,
    }

    private var connection: CustomTabsServiceConnection? = null

    /** Opens [url] over [activity]. */
    fun launch(
        activity: Activity,
        url: String,
        app: AppItem?,
        /** Feature 006: more menu items, such as "Next in playlist". */
        extraItems: List<Pair<String, PendingIntent>> = emptyList(),
        visibility: Visibility,
    ): Launched {
        val uri = Uri.parse(url)
        val provider = provider() ?: return openInDefaultBrowser(activity, uri)
        val pending = CustomTabsClient.newPendingSession(context, callback(visibility), SESSION_ID)
        val builder =
            CustomTabsIntent
                .Builder()
                .setPendingSession(pending)
                .setShowTitle(true)
                .setShareState(CustomTabsIntent.SHARE_STATE_ON)
        if (app != null) builder.addMenuItem(app.label, openInAppIntent(app))
        for ((label, action) in extraItems) builder.addMenuItem(label, action)
        val intent = builder.build()
        intent.intent.setPackage(provider)
        return try {
            intent.launchUrl(activity, uri)
            bind(provider, pending)
            Launched.CUSTOM_TAB
        } catch (_: ActivityNotFoundException) {
            openInDefaultBrowser(activity, uri)
        }
    }

    /** The tab is closed, or the app session is ending: stop listening. */
    fun release() {
        connection?.let { conn ->
            try {
                context.unbindService(conn)
            } catch (_: IllegalArgumentException) {
                // Not bound any more (the browser's service went away for good).
            }
        }
        connection = null
    }

    /**
     * The browser to use: the default one if it supports Custom Tabs, else any that does (a device
     * with several browsers and no default still gets an in-app browser).
     */
    private fun provider(): String? {
        val supporting =
            context.packageManager
                .queryIntentServices(Intent(CustomTabsService.ACTION_CUSTOM_TABS_CONNECTION), 0)
                .map { it.serviceInfo.packageName }
        return CustomTabsClient.getPackageName(context, supporting)
    }

    private fun callback(visibility: Visibility) =
        object : CustomTabsCallback() {
            override fun onNavigationEvent(
                navigationEvent: Int,
                extras: Bundle?,
            ) {
                when (navigationEvent) {
                    TAB_SHOWN -> visibility.changed(shown = true)
                    TAB_HIDDEN -> visibility.changed(shown = false)
                }
            }
        }

    /** Binds the browser's service and attaches [pending] when it connects, for shown/hidden events. */
    private fun bind(
        provider: String,
        pending: CustomTabsSession.PendingSession,
    ) {
        release()
        val conn =
            object : CustomTabsServiceConnection() {
                override fun onCustomTabsServiceConnected(
                    name: ComponentName,
                    client: CustomTabsClient,
                ) {
                    client.attachSession(pending)
                }

                // Kept bound: Android reconnects if the browser's service restarts; release() unbinds.
                override fun onServiceDisconnected(name: ComponentName) = Unit
            }
        if (CustomTabsClient.bindCustomTabsService(context, provider, conn)) connection = conn
    }

    private fun openInAppIntent(app: AppItem): PendingIntent =
        PendingIntent.getActivity(
            context,
            app.pkg.hashCode(),
            Intent(context, OpenInAppActivity::class.java)
                .putExtra(OpenInAppActivity.EXTRA_PACKAGE, app.pkg)
                .putExtra(OpenInAppActivity.EXTRA_ADDRESS, app.address),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private fun openInDefaultBrowser(
        activity: Activity,
        uri: Uri,
    ): Launched =
        // A browser, never another app that claims the link (a source's own app is the user's choice).
        if (Browsers.tryOpen(activity, uri)) {
            Launched.DEFAULT_BROWSER
        } else {
            Log.w(TAG, "No browser to open the item")
            Launched.NONE
        }

    private companion object {
        const val TAG = "MeTime"
        const val SESSION_ID = 4
    }
}
