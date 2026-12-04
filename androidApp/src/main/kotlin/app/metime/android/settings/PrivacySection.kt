package app.metime.android.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import app.metime.android.R
import app.metime.android.open.Browsers
import app.metime.android.theme.Tokens

/**
 * Crash reports and usage diagnostics (T080, FR-016): both on by default (Constitution III v2.0),
 * explained in the section. Turning one off is instant; turning it back on first shows what is
 * sent, to whom and why, and only a confirmation turns it on.
 */
fun LazyListScope.privacySection(
    state: SettingsState,
    actions: SettingsActions,
) {
    item { SectionHeader(R.string.settings_privacy) }
    item {
        PrivacyToggles(state, actions)
    }
    // Both are on by default, so what they send, to whom and why is explained right here (FR-016).
    item {
        Text(
            stringResource(R.string.settings_privacy_explanation),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier =
                Modifier
                    .padding(horizontal = Tokens.Spacing.m, vertical = Tokens.Spacing.xs)
                    .testTag("text_privacy_explanation"),
        )
    }
    // Feature 004 (FR-026; YouTube Developer Policies III.A): always reachable.
    item { YouTubeApiServices() }
}

@Composable
private fun YouTubeApiServices() {
    val context = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.foundation.layout.Column(
        Modifier.padding(horizontal = Tokens.Spacing.m, vertical = Tokens.Spacing.xs).testTag("text_youtube_api"),
    ) {
        Text(
            stringResource(R.string.settings_youtube_api),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        androidx.compose.material3.TextButton(onClick = {
            Browsers.open(context, android.net.Uri.parse(YOUTUBE_TERMS))
        }, modifier = Modifier.testTag("link_youtube_terms")) {
            Text(stringResource(R.string.settings_youtube_terms))
        }
        androidx.compose.material3.TextButton(onClick = {
            Browsers.open(context, android.net.Uri.parse(GOOGLE_PRIVACY))
        }, modifier = Modifier.testTag("link_google_privacy")) {
            Text(stringResource(R.string.settings_google_privacy))
        }
    }
}

private const val YOUTUBE_TERMS = "https://www.youtube.com/t/terms"
private const val GOOGLE_PRIVACY = "https://policies.google.com/privacy"

@Composable
private fun PrivacyToggles(
    state: SettingsState,
    actions: SettingsActions,
) {
    var open by rememberSaveable { mutableStateOf<Disclosure?>(null) }
    PrivacySwitch(
        tag = "switch_crash_reports",
        title = R.string.settings_crash_reports,
        summary = R.string.settings_crash_reports_summary,
        checked = state.crashReports,
    ) { on -> if (on) open = Disclosure.CRASH_REPORTS else actions.setCrashReports(false, null) }
    PrivacySwitch(
        tag = "switch_usage_diagnostics",
        title = R.string.settings_usage_diagnostics,
        summary = R.string.settings_usage_diagnostics_summary,
        checked = state.usageDiagnostics,
    ) { on -> if (on) open = Disclosure.USAGE_DIAGNOSTICS else actions.setUsageDiagnostics(false, null) }

    open?.let { disclosure ->
        PrivacyDisclosureSheet(
            disclosure = disclosure,
            onConfirm = { at ->
                open = null
                when (disclosure) {
                    Disclosure.CRASH_REPORTS -> actions.setCrashReports(true, at)
                    Disclosure.USAGE_DIAGNOSTICS -> actions.setUsageDiagnostics(true, at)
                }
            },
            onCancel = { open = null },
        )
    }
}

@Composable
private fun PrivacySwitch(
    tag: String,
    title: Int,
    summary: Int,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    ListItem(
        headlineContent = { Text(stringResource(title)) },
        supportingContent = { Text(stringResource(summary)) },
        // The switch is part of the row: one control, labelled by the row's text.
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
        modifier =
            Modifier
                .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
                .testTag(tag),
    )
}
