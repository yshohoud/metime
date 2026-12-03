package app.metime.android.settings

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.metime.android.R
import app.metime.android.open.Browsers
import app.metime.android.theme.Tokens
import com.mikepenz.aboutlibraries.ui.compose.m3.LibrariesContainer
import com.mikepenz.aboutlibraries.ui.compose.produceLibraries
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Version, privacy policy, licences and support (T081, FR-016 About). */
fun LazyListScope.aboutSection(
    state: SettingsState,
    actions: SettingsActions,
) {
    item { SectionHeader(R.string.settings_about) }
    item {
        ListItem(
            headlineContent = { Text(stringResource(R.string.settings_version)) },
            trailingContent = { Text(stringResource(R.string.settings_version_value, state.version, state.build)) },
            modifier = Modifier.testTag("row_version"),
        )
    }
    item { LinkRow(R.string.settings_privacy_policy, Tokens.Links.PRIVACY_POLICY, "row_privacy_policy") }
    item {
        ListItem(
            headlineContent = { Text(stringResource(R.string.settings_licenses)) },
            modifier = Modifier.clickable(onClick = actions::openLicenses).testTag("row_licenses"),
        )
    }
    item { LinkRow(R.string.settings_support, Tokens.Links.SUPPORT, "row_support") }
}

@Composable
private fun LinkRow(
    label: Int,
    url: String,
    tag: String,
) {
    val context = LocalContext.current
    ListItem(
        headlineContent = { Text(stringResource(label)) },
        modifier = Modifier.clickable { Browsers.open(context, Uri.parse(url)) }.testTag(tag),
    )
}

/** Open-source licences, generated from the dependency graph at build time (AboutLibraries). */
@Composable
fun LicensesScreen(modifier: Modifier = Modifier) {
    val resources = LocalContext.current.resources
    val libraries by produceLibraries {
        withContext(Dispatchers.IO) {
            resources.openRawResource(R.raw.aboutlibraries).bufferedReader().use { it.readText() }
        }
    }
    LibrariesContainer(libraries, modifier.fillMaxSize().testTag("screen_licenses"))
}
