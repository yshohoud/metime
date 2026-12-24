package app.metime.android.shell

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleStartEffect
import app.metime.android.R
import app.metime.android.insights.InsightsEmptyState
import app.metime.android.library.LibraryScreen
import app.metime.android.lookup.LookupScheduler
import app.metime.android.music.AlbumScreen
import app.metime.android.player.FullPlayerSheet
import app.metime.android.player.LocalPictureLoader
import app.metime.android.player.MiniPlayer
import app.metime.android.player.VideoPlayer
import app.metime.android.playlists.PlaylistBar
import app.metime.android.playlists.PlaylistOverlays
import app.metime.android.playlists.PlaylistsArea
import app.metime.android.settings.ExportDialog
import app.metime.android.settings.SettingsRoute
import app.metime.android.share.SetAsideSharesNotice
import app.metime.android.shows.AddDone
import app.metime.android.shows.AddShowSheet
import app.metime.android.shows.ShowRoute
import app.metime.android.shows.ShowScreen
import app.metime.core.StartupState
import app.metime.core.music.ScanReason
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
    RunFeedChecks(session)
    RescanMusic(session)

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
        CompositionLocalProvider(LocalPictureLoader provides session.pictures.imageLoader) {
            AreaContent(session, area, showLowStorage, onDismissLowStorage = { showLowStorage = false })
        }
    }
    ShowsOverlays(session)
    PlaylistOverlays(session)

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

/** The area's screen, or a show's over the Library (feature 005), with the mini player below. */
@Composable
private fun AreaContent(
    session: AppSession,
    area: Area,
    showLowStorage: Boolean,
    onDismissLowStorage: () -> Unit,
) {
    val showRoute by session.showRoute.collectAsState()
    val albumRoute by session.albumRoute.collectAsState()
    Column(Modifier.fillMaxSize()) {
        if (showLowStorage) LowStorageBanner(onDismiss = onDismissLowStorage)
        if (area == Area.LIBRARY && showRoute == null) SetAsideSharesNotice(session)
        Box(Modifier.weight(1f)) {
            val route = showRoute
            val album = albumRoute
            when {
                // Feature 007: an album over the Library; Back returns to it.
                album != null && area == Area.LIBRARY ->
                    AlbumScreen(session, album, onBack = { session.albumRoute.value = null })
                // Back returns to the Library.
                route != null && area == Area.LIBRARY ->
                    ShowScreen(session, route, onBack = {
                        session.showRoute.value =
                            null
                    })
                area == Area.LIBRARY -> LibraryScreen(session)
                area == Area.PLAYLISTS -> PlaylistsArea(session)
                area == Area.INSIGHTS -> InsightsEmptyState()
                else -> SettingsRoute(session)
            }
            Notices(session, Modifier.align(Alignment.BottomCenter))
        }
        PlaylistBar(session)
        ShowsPlayer(session)
    }
}

/** Feature 007: music folders are read again when MeTime comes back, for what changed meanwhile. */
@Composable
private fun RescanMusic(session: AppSession) {
    val scans = session.musicScans ?: return
    LifecycleStartEffect(scans) {
        scans.rescan(ScanReason.FOREGROUND)
        onStopOrDispose { }
    }
}

/** Feature 005: shows are checked only while MeTime is on screen (research R11). */
@Composable
private fun RunFeedChecks(session: AppSession) {
    val runner = session.feedChecks ?: return
    LifecycleStartEffect(runner) {
        runner.start()
        onStopOrDispose { runner.stop() }
    }
}

/** Feature 005: the episode playing, above the navigation, and its full player and video. */
@Composable
private fun ShowsPlayer(session: AppSession) {
    val player = session.episodes ?: return
    var expanded by rememberSaveable { mutableStateOf(false) }
    val video by player.showsVideo.collectAsState()
    val message by player.message.collectAsState()
    // Every kind opens the full player, with Stop; a video's picture is a button there (T099 review).
    MiniPlayer(player, onExpand = { expanded = true })
    if (expanded) FullPlayerSheet(player, onDismiss = { expanded = false })
    if (video) VideoPlayer(player, onClose = { player.showVideo(false) })
    message?.let { text ->
        AlertDialog(
            onDismissRequest = player::dismissMessage,
            confirmButton = { TextButton(onClick = player::dismissMessage) { Text(stringResource(R.string.ok)) } },
            text = { Text(text) },
            modifier = Modifier.testTag("player_message"),
        )
    }
}

/** Feature 005: "Add item", opening the show it added, or saying the link was saved. */
@Composable
private fun ShowsOverlays(session: AppSession) {
    val adding by session.addShow.collectAsState()
    val context = LocalContext.current
    // Feature 007: the folder with the user's music; each album in it is added (research R4).
    val pickFolder =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) session.musicScans?.add(uri)
        }
    val res = LocalResources.current
    adding?.let { request ->
        AddShowSheet(
            core = session.core,
            request = request,
            onAddMusic =
                session.musicScans?.let {
                    {
                        session.addShow.value = null
                        pickFolder.launch(null)
                    }
                },
            done =
                AddDone(
                    onShow = { itemId ->
                        session.addShow.value = null
                        session.showRoute.value = ShowRoute(itemId)
                    },
                    onSaved = { already ->
                        session.addShow.value = null
                        // Its title and picture are looked up as a share's are.
                        LookupScheduler.now(context, afterShare = true)
                        val text = if (already) R.string.share_already_saved else R.string.share_saved
                        session.notices.tryEmit(res.getString(text))
                    },
                ),
            onDismiss = { session.addShow.value = null },
        )
    }
}

/** Feature 006: short messages from anywhere ("Added to Commute"), above the player. */
@Composable
private fun Notices(
    session: AppSession,
    modifier: Modifier,
) {
    val host = remember { androidx.compose.material3.SnackbarHostState() }
    LaunchedEffect(session) { session.notices.collect { host.showSnackbar(it) } }
    // Collected here, not in the session: an endless collect there would hold up closing it.
    LaunchedEffect(session) { session.musicScans?.notices?.collect { session.notices.emit(it) } }
    androidx.compose.material3.SnackbarHost(host, modifier.testTag("notices"))
}
