package app.metime.android.playlists

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import app.metime.android.MainActivity
import app.metime.android.MeTimeApplication

/**
 * "Next in playlist" from the custom tab's menu (FR-041, T035): a PendingIntent the browser starts.
 * Not exported. It moves the playlist on and brings MeTime back over the tab, which closes it, so
 * the next entry opens; then it finishes at once.
 */
class PlaylistNextActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val session = (application as MeTimeApplication).session.value
        session.launch { playlistPlayback.next() }
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
        finish()
    }

    companion object {
        fun pendingIntent(context: Context): PendingIntent =
            PendingIntent.getActivity(
                context,
                REQUEST,
                Intent(context, PlaylistNextActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )

        private const val REQUEST = 6006
    }
}
