package app.metime.android.open

import android.app.Activity
import android.os.Bundle
import android.widget.Toast
import app.metime.android.MeTimeApplication
import app.metime.android.R
import app.metime.core.open.sources.SourceProfiles

/**
 * "Open in <app>" from the custom tab's menu (FR-012, research R2): a PendingIntent the browser
 * starts. Not exported; it opens only an https address in a package one of MeTime's source
 * profiles names, then finishes at once.
 */
class OpenInAppActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pkg = intent.getStringExtra(EXTRA_PACKAGE)
        val address = intent.getStringExtra(EXTRA_ADDRESS)
        val known = SourceProfiles.apps.flatMap { it.androidPackages }
        val opened =
            pkg != null &&
                pkg in known &&
                address != null &&
                address.startsWith("https://") &&
                (application as MeTimeApplication).externalApps.open(this, pkg, address)
        if (!opened) Toast.makeText(this, R.string.open_in_app_failed, Toast.LENGTH_SHORT).show()
        finish()
    }

    companion object {
        const val EXTRA_PACKAGE = "app.metime.android.open.PACKAGE"
        const val EXTRA_ADDRESS = "app.metime.android.open.ADDRESS"
    }
}
