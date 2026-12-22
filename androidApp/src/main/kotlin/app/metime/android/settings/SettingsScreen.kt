package app.metime.android.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import app.metime.android.BuildVariantHooks
import app.metime.android.R
import app.metime.android.theme.Tokens

/**
 * The Settings area (T082, FR-016): Opening items (feature 004), Storage, Your data, About and
 * Privacy, in that order. Only
 * settings for shipped features appear (FR-017).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    state: SettingsState,
    actions: SettingsActions,
) {
    var showLicenses by rememberSaveable { mutableStateOf(false) }
    if (showLicenses) {
        BackHandler { showLicenses = false }
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(R.string.settings_licenses)) },
                    navigationIcon = {
                        IconButton(onClick = { showLicenses = false }) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.back),
                            )
                        }
                    },
                )
            },
        ) { padding -> LicensesScreen(Modifier.padding(padding)) }
        return
    }
    val withLicenses =
        object : SettingsActions by actions {
            override fun openLicenses() {
                showLicenses = true
            }
        }
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection).testTag("empty_settings"),
        topBar = { LargeTopAppBar(title = { Text(stringResource(R.string.area_settings)) }, scrollBehavior = scroll) },
    ) { padding ->
        LazyColumn(contentPadding = padding) {
            openingSection(state, withLicenses)
            playingSection(state, withLicenses)
            if (state.showMusic) musicSection(state, withLicenses)
            storageSection(state)
            yourDataSection(withLicenses)
            aboutSection(state, withLicenses)
            // Last, as the project owner decided (spec FR-016, 2026-11-29).
            privacySection(state, withLicenses)
            item { BuildVariantHooks.DebugSettingsEntry() }
        }
    }
}

@Composable
internal fun SectionHeader(title: Int) {
    Text(
        stringResource(title),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier =
            Modifier
                .padding(
                    start = Tokens.Spacing.m,
                    end = Tokens.Spacing.m,
                    top = Tokens.Spacing.l,
                    bottom = Tokens.Spacing.xs,
                ).semantics { heading() },
    )
}
