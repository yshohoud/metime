package app.metime.android.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.metime.android.R

/** Export and erase (T081, FR-016 Your data). The flows themselves are US4. */
fun LazyListScope.yourDataSection(actions: SettingsActions) {
    item { SectionHeader(R.string.settings_your_data) }
    item {
        ListItem(
            headlineContent = { Text(stringResource(R.string.settings_export)) },
            supportingContent = { Text(stringResource(R.string.settings_export_summary)) },
            modifier = Modifier.clickable(onClick = actions::export).testTag("row_export"),
        )
    }
    item {
        ListItem(
            headlineContent = {
                Text(
                    stringResource(R.string.settings_erase),
                    color = MaterialTheme.colorScheme.error,
                )
            },
            supportingContent = { Text(stringResource(R.string.settings_erase_summary)) },
            modifier = Modifier.clickable(onClick = actions::erase).testTag("row_erase"),
        )
    }
}
