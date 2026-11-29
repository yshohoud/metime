package app.metime.android.settings

import android.text.format.Formatter
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.metime.android.R

/** Total storage MeTime uses (T081, FR-016 Storage). Running totals show while it counts. */
fun LazyListScope.storageSection(state: SettingsState) {
    item { SectionHeader(R.string.settings_storage) }
    item {
        val context = LocalContext.current
        val value =
            state.storageBytes?.let { Formatter.formatShortFileSize(context, it) }
                ?: stringResource(R.string.settings_storage_counting)
        ListItem(
            headlineContent = { Text(stringResource(R.string.settings_storage_used)) },
            trailingContent = { Text(value) },
            modifier = Modifier.testTag("row_storage"),
        )
    }
}
