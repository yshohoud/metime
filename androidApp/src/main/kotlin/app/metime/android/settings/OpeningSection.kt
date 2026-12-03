package app.metime.android.settings

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.ListItem
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import app.metime.android.R

/**
 * Opening items (feature 004, FR-055): off by default, items open in MeTime; on, each opens in its
 * source app when that app is installed, and in MeTime otherwise.
 */
fun LazyListScope.openingSection(
    state: SettingsState,
    actions: SettingsActions,
) {
    item { SectionHeader(R.string.settings_opening) }
    item {
        ListItem(
            headlineContent = { Text(stringResource(R.string.settings_open_in_source_app)) },
            supportingContent = { Text(stringResource(R.string.settings_open_in_source_app_summary)) },
            // The switch is part of the row: one control, labelled by the row's text.
            trailingContent = { Switch(checked = state.openInSourceApp, onCheckedChange = null) },
            modifier =
                Modifier
                    .toggleable(
                        value = state.openInSourceApp,
                        role = Role.Switch,
                        onValueChange = actions::setOpenInSourceApp,
                    ).testTag("switch_open_in_source_app"),
        )
    }
}
