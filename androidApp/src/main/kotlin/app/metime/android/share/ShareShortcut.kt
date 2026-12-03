package app.metime.android.share

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import app.metime.android.MainActivity
import app.metime.android.R

/**
 * "Save to MeTime Library" in the share sheet's top row (Direct Share): a sharing shortcut for the share
 * target in `res/xml/shortcuts.xml`. Choosing it sends the share to [ShareActivity] as usual. It also
 * shows in the app icon's long-press menu, where it opens the Library (androidx never sends a shortcut
 * kept off the launcher to the system, so it would miss the share sheet too). Publishing the same
 * shortcut again just replaces it, so this runs at every start.
 */
object ShareShortcut {
    const val ID = "save_to_metime"
    const val CATEGORY = "app.metime.android.category.SAVE_SHARE_TARGET"

    fun publish(context: Context) {
        // "Library" under the MeTime icon in the share sheet; the long label where there's room.
        val label = context.getString(R.string.share_shortcut_label)
        val longLabel = context.getString(R.string.share_shortcut_long_label)
        val shortcut =
            ShortcutInfoCompat
                .Builder(context, ID)
                .setShortLabel(label)
                .setLongLabel(longLabel)
                .setIcon(IconCompat.createWithResource(context, R.drawable.shortcut_save))
                .setCategories(setOf(CATEGORY))
                .setLongLived(true)
                // From the icon's long-press menu: opens the Library.
                .setIntent(Intent(context, MainActivity::class.java).setAction(Intent.ACTION_MAIN))
                .build()
        ShortcutManagerCompat.pushDynamicShortcut(context, shortcut)
    }

    /** Tells Android a share was saved, which raises the shortcut's rank in the share sheet. */
    fun reportUsed(context: Context) = ShortcutManagerCompat.reportShortcutUsed(context, ID)
}
