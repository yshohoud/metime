package app.metime.android.open

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log
import app.metime.core.open.ExternalApp

/**
 * The sources' own apps on this device (research R3, FR-012). Each package is declared in the
 * manifest's `<queries>`, so Android lets MeTime see whether it's installed; AppDeclarationsTest
 * checks every app the core knows is declared (research R10).
 */
class ExternalApps(
    private val context: Context,
    /** Debug builds and UI tests: packages to treat as installed. Release builds pass null. */
    private val fakeInstalled: (() -> Set<String>?)? = null,
) {
    /** The installed package for [app], or null when none of its packages is installed. */
    fun installedPackage(app: ExternalApp): String? {
        val fake = fakeInstalled?.invoke()
        return app.androidPackages.firstOrNull { pkg -> fake?.contains(pkg) ?: isInstalled(pkg) }
    }

    private fun isInstalled(pkg: String): Boolean =
        try {
            context.packageManager.getPackageInfo(pkg, 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }

    /** Opens [address] in [pkg]. Returns false when the app can't open it (uninstalled meanwhile). */
    fun open(
        from: Context,
        pkg: String,
        address: String,
    ): Boolean =
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(address)).setPackage(pkg)
            // An app with several screens for the link (Facebook) would make Android ask which one:
            // the one that matches the link best is named, so it opens at once, on the item
            // (Facebook's catch-all screen only shows its feed; tester's report, 2026-12-03).
            from.packageManager
                .queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
                .takeIf { it.size > 1 }
                ?.maxWithOrNull(compareBy({ it.priority }, { it.match }))
                ?.let { intent.setClassName(pkg, it.activityInfo.name) }
            // From a MeTime screen, no new stack is asked for: the apps take their own anyway
            // (YouTube, Instagram and Facebook, tested 2026-12-03), and Facebook shows only its feed
            // when asked for one.
            if (from !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            from.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            Log.w(TAG, "The app couldn't open the item")
            false
        }

    private companion object {
        const val TAG = "MeTime"
    }
}
