package app.metime.android.shell

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.compose.LifecycleEventEffect
import app.metime.android.R
import app.metime.android.insights.InsightsEmptyState
import app.metime.android.library.LibraryEmptyState
import app.metime.android.playlists.PlaylistsEmptyState
import app.metime.android.settings.SettingsScreen
import app.metime.core.StartupState
import app.metime.core.navigation.Area
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The four main areas with adaptive navigation: a bar on phones, a rail on medium widths and a
 * drawer on large screens (T042, FR-003, FR-015).
 */
@Composable
fun MeTimeShell(
    session: AppSession,
    initialArea: Area,
    startup: StartupState,
) {
    var area by rememberSaveable { mutableStateOf(initialArea) }
    var showLowStorage by rememberSaveable { mutableStateOf(startup is StartupState.ReadyLowStorage) }
    var showRecovered by rememberSaveable { mutableStateOf(startup is StartupState.LibraryRecovered) }

    // The app's process lifecycle (not the activity's), so rotation doesn't count as leaving (T042).
    val process = ProcessLifecycleOwner.get()
    LifecycleEventEffect(Lifecycle.Event.ON_STOP, process) {
        val onScreen = area
        session.launch { navigation.recordBackgrounded(onScreen) }
    }
    // A still-running app that comes back after a day opens the Library (FR-006, T124).
    LifecycleEventEffect(Lifecycle.Event.ON_START, process) {
        val onScreen = area
        session.launch {
            val next = navigation.areaOnReturn(onScreen)
            withContext(Dispatchers.Main) { if (area == onScreen) area = next }
        }
    }

    NavigationSuiteScaffold(
        navigationSuiteItems = {
            Area.entries.forEach { item ->
                val spec = item.spec()
                item(
                    selected = area == item,
                    onClick = {
                        area = item
                        session.launch { navigation.recordArea(item) }
                    },
                    icon = { Icon(if (area == item) spec.selectedIcon else spec.icon, contentDescription = null) },
                    label = { Text(stringResource(spec.label)) },
                    modifier = Modifier.testTag("nav_${item.wireName}"),
                )
            }
        },
    ) {
        Column(Modifier.fillMaxSize()) {
            if (showLowStorage) LowStorageBanner(onDismiss = { showLowStorage = false })
            when (area) {
                Area.LIBRARY -> LibraryEmptyState()
                Area.PLAYLISTS -> PlaylistsEmptyState()
                Area.INSIGHTS -> InsightsEmptyState()
                Area.SETTINGS -> SettingsScreen()
            }
        }
    }

    if (showRecovered && startup is StartupState.LibraryRecovered) {
        LibraryRecoveredDialog(startup.report, onDismiss = { showRecovered = false })
    }
}

private class AreaSpec(
    val label: Int,
    val icon: ImageVector,
    val selectedIcon: ImageVector,
)

private fun Area.spec(): AreaSpec =
    when (this) {
        Area.LIBRARY -> AreaSpec(R.string.area_library, Icons.Outlined.VideoLibrary, Icons.Filled.VideoLibrary)
        Area.PLAYLISTS ->
            AreaSpec(
                R.string.area_playlists,
                Icons.AutoMirrored.Outlined.PlaylistPlay,
                Icons.AutoMirrored.Filled.PlaylistPlay,
            )
        Area.INSIGHTS -> AreaSpec(R.string.area_insights, Icons.Outlined.Insights, Icons.Filled.Insights)
        Area.SETTINGS -> AreaSpec(R.string.area_settings, Icons.Outlined.Settings, Icons.Filled.Settings)
    }
