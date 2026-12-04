package app.metime.android.open

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import app.metime.android.R

/** Opening an address in a browser, never in another app that claims the link (FR-006). */
object Browsers {
    /** Opens [uri] in the browser [pick] chooses; false when the device has none. */
    fun tryOpen(
        from: Context,
        uri: Uri,
    ): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
        // Named outright, so Android never asks which app to use (tester's report, 2026-12-02).
        val browser = pick(from) ?: return false
        return try {
            from.startActivity(intent.setPackage(browser))
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }

    fun open(
        from: Context,
        uri: Uri,
    ) {
        if (!tryOpen(from, uri)) Toast.makeText(from, R.string.open_no_browser, Toast.LENGTH_SHORT).show()
    }

    /**
     * The browser to use: the user's default browser, else Chrome, else the first one installed. Only
     * apps that are browsers count, so a source's own app (which may claim its links) is never picked.
     */
    fun pick(context: Context): String? {
        val pm = context.packageManager
        val browsers =
            pm
                .queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_BROWSER), 0)
                .map { it.activityInfo.packageName }
                .distinct()
        // An address no app claims resolves to the default browser, or to the system's chooser.
        val probe = Intent(Intent.ACTION_VIEW, Uri.parse(PROBE)).addCategory(Intent.CATEGORY_BROWSABLE)
        val default = pm.resolveActivity(probe, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        return default?.takeIf { it in browsers } ?: browsers.firstOrNull { it == CHROME } ?: browsers.firstOrNull()
    }

    private const val PROBE = "https://example.com/"
    private const val CHROME = "com.android.chrome"
}
