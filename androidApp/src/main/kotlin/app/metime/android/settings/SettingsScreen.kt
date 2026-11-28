package app.metime.android.settings

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.metime.android.BuildVariantHooks
import app.metime.android.R

/** The Settings area. Its sections (Privacy, Storage, Your data, About) arrive with US3 (T082). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen() {
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection).testTag("empty_settings"),
        topBar = { LargeTopAppBar(title = { Text(stringResource(R.string.area_settings)) }, scrollBehavior = scroll) },
    ) { padding ->
        LazyColumn(contentPadding = padding) {
            item { BuildVariantHooks.DebugSettingsEntry() }
        }
    }
}
