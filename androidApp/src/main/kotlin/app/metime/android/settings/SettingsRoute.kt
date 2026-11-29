package app.metime.android.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.metime.android.BuildConfig
import app.metime.android.MeTimeApplication
import app.metime.android.shell.AppSession
import app.metime.core.storage.StorageUsage
import kotlin.time.Instant

/** Connects the Settings screen to the core: saved settings, storage usage and their changes. */
@Composable
fun SettingsRoute(session: AppSession) {
    val core = session.core
    val settings by core.settings.current.collectAsStateWithLifecycle()
    var storage by remember(core) { mutableStateOf<StorageUsage?>(null) }
    // Counted each time Settings opens, so the number is current (R12).
    LaunchedEffect(core) { core.storage.usage().collect { storage = it } }
    var exporting by rememberSaveable { mutableStateOf(false) }
    var erasing by rememberSaveable { mutableStateOf(false) }
    val app = LocalContext.current.applicationContext as MeTimeApplication
    val actions =
        remember(session) {
            CoreSettingsActions(session, onExport = { exporting = true }, onErase = { erasing = true })
        }
    if (exporting) ExportDialog(export = core.export::export, onDone = { exporting = false })
    if (erasing) {
        EraseConfirmation(
            onErase = {
                erasing = false
                app.eraseAll()
            },
            onCancel = { erasing = false },
        )
    }
    SettingsScreen(
        state =
            SettingsState(
                crashReports = settings.crashReports.enabled,
                usageDiagnostics = settings.usageDiagnostics.enabled,
                storageBytes = storage?.totalBytes,
                storageFinal = storage?.isFinal ?: false,
                version = BuildConfig.VERSION_NAME,
                build = BuildConfig.VERSION_CODE.toString(),
            ),
        actions = actions,
    )
}

/**
 * Saves each change on the library thread. The switches show the saved value, so a write that
 * fails leaves the switch where it was (FR-018).
 */
private class CoreSettingsActions(
    private val session: AppSession,
    private val onExport: () -> Unit,
    private val onErase: () -> Unit,
) : SettingsActions {
    override fun setCrashReports(
        enabled: Boolean,
        consentedAtMillis: Long?,
    ) {
        session.launch { settings.setCrashReports(enabled, consentedAtMillis?.let(Instant::fromEpochMilliseconds)) }
    }

    override fun setUsageDiagnostics(
        enabled: Boolean,
        consentedAtMillis: Long?,
    ) {
        session.launch { settings.setUsageDiagnostics(enabled, consentedAtMillis?.let(Instant::fromEpochMilliseconds)) }
    }

    override fun export() = onExport()

    override fun erase() = onErase()

    override fun openLicenses() = Unit
}
