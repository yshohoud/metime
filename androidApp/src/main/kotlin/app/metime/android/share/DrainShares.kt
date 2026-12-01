package app.metime.android.share

import android.util.Log
import app.metime.core.AppCore
import java.io.IOException

/**
 * Applies shares waiting in the inbox (feature 003, invariant 6). An inbox that can't be read now
 * is left as it is for the next try; nothing in it is lost.
 */
suspend fun AppCore.drainShares() {
    try {
        val report = capture.drainInbox()
        if (report.applied + report.waiting + report.quarantined > 0) {
            Log.i(
                "MeTime",
                "Shares applied: ${report.applied}, waiting: ${report.waiting}, set aside: ${report.quarantined}",
            )
        }
    } catch (e: IOException) {
        Log.w("MeTime", "Waiting shares couldn't be applied now (${e::class.simpleName})")
    }
}
