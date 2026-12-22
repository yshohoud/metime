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
 * Opening items (feature 004, FR-055): on by default, each item opens in its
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

/**
 * Music (feature 007): "Find album covers online", on by default. Albums from the user's folders
 * without a sharp cover get one from public catalogues, sending only the album's and artist's names.
 */
fun LazyListScope.musicSection(
    state: SettingsState,
    actions: SettingsActions,
) {
    item { SectionHeader(R.string.settings_music) }
    item {
        ListItem(
            headlineContent = { Text(stringResource(R.string.settings_music_covers_online)) },
            supportingContent = { Text(stringResource(R.string.settings_music_covers_online_summary)) },
            // The switch is part of the row: one control, labelled by the row's text.
            trailingContent = { Switch(checked = state.musicCoversOnline, onCheckedChange = null) },
            modifier =
                Modifier
                    .toggleable(
                        value = state.musicCoversOnline,
                        role = Role.Switch,
                        onValueChange = actions::setMusicCoversOnline,
                    ).testTag("switch_music_covers_online"),
        )
    }
}

/**
 * Playing: "Play next automatically", on by default. A playlist moves on when an item ends, and a
 * podcast episode played on its own is followed by its show's next newer one; off, playing stops.
 */
fun LazyListScope.playingSection(
    state: SettingsState,
    actions: SettingsActions,
) {
    item { SectionHeader(R.string.settings_playing) }
    item {
        ListItem(
            headlineContent = { Text(stringResource(R.string.settings_auto_play_next)) },
            supportingContent = { Text(stringResource(R.string.settings_auto_play_next_summary)) },
            // The switch is part of the row: one control, labelled by the row's text.
            trailingContent = { Switch(checked = state.autoPlayNext, onCheckedChange = null) },
            modifier =
                Modifier
                    .toggleable(
                        value = state.autoPlayNext,
                        role = Role.Switch,
                        onValueChange = actions::setAutoPlayNext,
                    ).testTag("switch_auto_play_next"),
        )
    }
}
