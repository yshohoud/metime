package app.metime.android.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.metime.android.BuildVariantHooks
import app.metime.android.MeTimeApplication
import app.metime.android.settings.ExportDialog
import app.metime.core.StartupState
import app.metime.core.navigation.Area
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Chooses what to show for the current startup state (T041, T045). */
@Composable
fun MeTimeRoot(app: MeTimeApplication) {
    val session by app.session.collectAsState()
    val restarting by app.restarting.collectAsState()
    if (restarting) return // Briefly blank while the old session closes and a new one starts.
    key(session) {
        val startup by session.startup.collectAsState()
        val progress by session.progress.collectAsState()
        val failed by session.failed.collectAsState()
        val state = startup
        when {
            failed -> UnexpectedErrorScreen(onTryAgain = { app.restartCore() })
            state == null && progress != null -> RepairProgressScreen(progress!!)
            state == null -> Unit // The splash screen is still showing.
            state is StartupState.MigrationFailed -> {
                var salvaging by rememberSaveable { mutableStateOf(false) }
                MigrationFailedScreen(onExport = { salvaging = true })
                if (salvaging) ExportDialog(export = session.core.export::salvageExport, onDone = { salvaging = false })
            }
            state is StartupState.RepairNeedsSpace ->
                RepairNeedsSpaceScreen(state.neededBytes, onTryAgain = { app.restartCore() })
            else -> {
                val initialArea by produceState<Area?>(null, session) {
                    value = withContext(Dispatchers.IO) { session.core.navigation.initialArea() }
                }
                initialArea?.let { MeTimeShell(session, it, state) }
            }
        }
    }
    BuildVariantHooks.DebugOverlay()
}
