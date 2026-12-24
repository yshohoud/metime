package app.metime.android.settings

import android.database.sqlite.SQLiteException
import android.util.Log
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.metime.android.BuildConfig
import app.metime.android.BuildVariantHooks
import app.metime.android.MeTimeApplication
import app.metime.android.R
import app.metime.android.shell.AppSession
import app.metime.core.AppCore
import app.metime.core.storage.StorageUsage
import java.io.IOException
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
    var saveFailed by remember { mutableStateOf(false) }
    val app = LocalContext.current.applicationContext as MeTimeApplication
    val actions =
        remember(session) {
            CoreSettingsActions(
                session,
                onExport = { exporting = true },
                onErase = { erasing = true },
                onSaveFailed = { saveFailed = true },
            )
        }
    if (saveFailed) {
        AlertDialog(
            onDismissRequest = { saveFailed = false },
            text = { Text(stringResource(R.string.setting_save_failed)) },
            confirmButton = { TextButton(onClick = { saveFailed = false }) { Text(stringResource(R.string.ok)) } },
            modifier = Modifier.testTag("dialog_setting_save_failed"),
        )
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
                openInSourceApp = settings.openInSourceApp,
                autoPlayNext = settings.autoPlayNext,
                // The section holds only "Find album covers online": hidden where covers aren't looked up.
                showMusic = core.supportsMusicFolders && BuildVariantHooks.MUSIC_COVERS_ONLINE_ALLOWED,
                musicCoversOnline = settings.musicCoversOnline,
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
    private val onSaveFailed: () -> Unit,
) : SettingsActions {
    override fun setCrashReports(
        enabled: Boolean,
        consentedAtMillis: Long?,
    ) {
        save { settings.setCrashReports(enabled, consentedAtMillis?.let(Instant::fromEpochMilliseconds)) }
    }

    override fun setUsageDiagnostics(
        enabled: Boolean,
        consentedAtMillis: Long?,
    ) {
        save { settings.setUsageDiagnostics(enabled, consentedAtMillis?.let(Instant::fromEpochMilliseconds)) }
    }

    override fun setOpenInSourceApp(enabled: Boolean) {
        save { settings.setOpenInSourceApp(enabled) }
    }

    override fun setAutoPlayNext(enabled: Boolean) {
        save { settings.setAutoPlayNext(enabled) }
    }

    override fun setMusicCoversOnline(enabled: Boolean) {
        save { settings.setMusicCoversOnline(enabled) }
    }

    /** A failed save is told to the user, never only logged (FR-026, T144). */
    private fun save(block: suspend AppCore.() -> Unit) {
        session.launch {
            try {
                block()
            } catch (e: SQLiteException) {
                Log.w(TAG, "Setting not saved: ${e::class.simpleName}")
                onSaveFailed()
            } catch (e: IOException) {
                Log.w(TAG, "Setting not saved: ${e::class.simpleName}")
                onSaveFailed()
            }
        }
    }

    override fun export() = onExport()

    override fun erase() = onErase()

    override fun openLicenses() = Unit
}

private const val TAG = "MeTime"
