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
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.metime.android.R
import app.metime.android.insights.InsightsEmptyState
import app.metime.android.library.LibraryScreen
import app.metime.android.playlists.PlaylistsEmptyState
import app.metime.android.settings.ExportDialog
import app.metime.android.settings.SettingsRoute
import app.metime.android.share.SetAsideSharesNotice
import app.metime.core.StartupState
import app.metime.core.navigation.Area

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
    var salvaging by rememberSaveable { mutableStateOf(false) }

    // The app records leaving and re-checks on return at app level (MeTimeApplication, T135), so
    // it works even after this screen is gone. The shell publishes what is on screen and applies
    // corrections.
    // Published directly wherever the area changes, plus after every composition.
    fun show(next: Area) {
        area = next
        session.shownArea.value = next
    }
    SideEffect { session.shownArea.value = area }
    LaunchedEffect(session) { session.areaCorrections.collect { show(it) } }
    // An area restored after the process was killed may be stale: check it once (FR-006).
    LaunchedEffect(session) {
        val restored = area
        session.launch {
            val next = navigation.areaOnReturn(restored)
            if (next != restored) session.areaCorrections.emit(next)
        }
    }

    NavigationSuiteScaffold(
        layoutType = currentNavigationType(),
        navigationSuiteItems = {
            Area.entries.forEach { item ->
                val spec = item.spec()
                item(
                    selected = area == item,
                    onClick = {
                        show(item)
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
            if (area == Area.LIBRARY) SetAsideSharesNotice(session)
            when (area) {
                Area.LIBRARY -> LibraryScreen(session)
                Area.PLAYLISTS -> PlaylistsEmptyState()
                Area.INSIGHTS -> InsightsEmptyState()
                Area.SETTINGS -> SettingsRoute(session)
            }
        }
    }

    if (showRecovered && startup is StartupState.LibraryRecovered) {
        LibraryRecoveredDialog(
            startup.report,
            onDismiss = { showRecovered = false },
            onExport = {
                showRecovered = false
                salvaging = true
            },
        )
    }
    if (salvaging) {
        ExportDialog(export = session.core.export::salvageExport, onDone = { salvaging = false })
    }
}

@Composable
private fun currentNavigationType(): NavigationSuiteType {
    val window = LocalWindowInfo.current.containerSize
    return with(LocalDensity.current) {
        navigationTypeFor(
            window.width
                .toDp()
                .value
                .toInt(),
            window.height
                .toDp()
                .value
                .toInt(),
        )
    }
}

/**
 * Bar on phones held upright; rail when the width is medium or the height is compact (a phone on
 * its side); drawer on large screens (FR-015, Material window size classes).
 */
internal fun navigationTypeFor(
    widthDp: Int,
    heightDp: Int,
): NavigationSuiteType =
    when {
        widthDp >= EXPANDED_WIDTH_DP && heightDp >= COMPACT_HEIGHT_DP -> NavigationSuiteType.NavigationDrawer
        widthDp >= MEDIUM_WIDTH_DP -> NavigationSuiteType.NavigationRail
        else -> NavigationSuiteType.NavigationBar
    }

private const val MEDIUM_WIDTH_DP = 600
private const val EXPANDED_WIDTH_DP = 1200
private const val COMPACT_HEIGHT_DP = 480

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
