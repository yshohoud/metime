package app.metime.android.debug

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.metime.android.MeTimeApplication
import java.io.File
import java.io.RandomAccessFile

/** Settings row that opens the debug menu. Exists only in debug builds (T051). */
@Composable
fun DebugMenuEntry() {
    var open by remember { mutableStateOf(false) }
    ListItem(
        headlineContent = { Text("Debug menu") },
        supportingContent = { Text("Debug builds only") },
        leadingContent = { Icon(Icons.Outlined.BugReport, contentDescription = null) },
        modifier = Modifier.clickable { open = true }.testTag("debug_menu_entry"),
    )
    if (open) DebugMenu(onClose = { open = false })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DebugMenu(onClose: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as MeTimeApplication
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("Debug menu") },
                    actions = { TextButton(onClick = onClose) { Text("Done") } },
                )
            },
        ) { padding ->
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .testTag("debug_menu"),
            ) {
                OverrideSwitches(context, app)
                HorizontalDivider()
                StartupSimulations(context, app, onClose)
                HorizontalDivider()
                LibraryActions(context, app, onClose)
            }
        }
    }
}

@Composable
private fun OverrideSwitches(
    context: Context,
    app: MeTimeApplication,
) {
    var offset by remember { mutableStateOf(DebugSettings.clockOffsetHours(context)) }
    var failMigration by remember { mutableStateOf(DebugSettings.simulateMigrationFailure(context)) }
    ListItem(
        headlineContent = { Text("Move clock forward 25 hours") },
        supportingContent = { Text("Current offset: $offset h.") },
        trailingContent = {
            Switch(checked = offset != 0L, onCheckedChange = {
                offset = if (it) HOURS_PAST_RESTORE_WINDOW else 0
                DebugSettings.setClockOffsetHours(context, offset)
                app.restartCore()
            })
        },
    )
    ListItem(
        headlineContent = { Text("Simulate migration failure") },
        supportingContent = { Text("Restarts the core with a schema whose migration fails.") },
        trailingContent = {
            Switch(checked = failMigration, onCheckedChange = {
                failMigration = it
                DebugSettings.setSimulateMigrationFailure(context, it)
                app.restartCore()
            })
        },
    )
}

@Composable
private fun StartupSimulations(
    context: Context,
    app: MeTimeApplication,
    onClose: () -> Unit,
) {
    val simulated = DebugSettings.simulatedStartup(context)
    ListItem(headlineContent = { Text("Simulate startup state") })
    (listOf<String?>(null) + SimulatedStartup.all).forEach { name ->
        ListItem(
            headlineContent = { Text(name ?: "None (real startup)") },
            trailingContent = { if (simulated == name) Text("✓") },
            modifier =
                Modifier.clickable {
                    DebugSettings.setSimulatedStartup(context, name)
                    app.restartCore()
                    onClose()
                },
        )
    }
}

@Composable
private fun LibraryActions(
    context: Context,
    app: MeTimeApplication,
    onClose: () -> Unit,
) {
    Action("Load sample library (10,000 items)") {
        app.restartCore { copySampleLibrary(context) }
        onClose()
    }
    Action("Corrupt library (damage a page range)") {
        app.restartCore { damagePages(libraryFile(context)) }
        onClose()
    }
    Action("Destroy library (overwrite the header)") {
        app.restartCore { destroyHeader(libraryFile(context)) }
        onClose()
    }
    Action("Reset debug settings") {
        DebugSettings.reset(context)
        app.restartCore()
        onClose()
    }
}

@Composable
private fun Action(
    label: String,
    onClick: () -> Unit,
) = ListItem(headlineContent = { Text(label) }, modifier = Modifier.clickable(onClick = onClick))

private const val HOURS_PAST_RESTORE_WINDOW = 25L
private const val PAGE_SIZE = 4096
private const val HEADER_SIZE = 100

private fun libraryFile(context: Context) = File(context.filesDir, "metime/library.db")

private fun copySampleLibrary(context: Context) {
    val target = libraryFile(context)
    target.parentFile?.mkdirs()
    listOf("", "-wal", "-shm").forEach { File(target.path + it).delete() }
    context.assets.open("sample-library-10k.db").use { input -> target.outputStream().use { input.copyTo(it) } }
}

private fun damagePages(db: File) {
    if (!db.exists()) return
    RandomAccessFile(db, "rw").use { file ->
        val pages = (file.length() / PAGE_SIZE).toInt()
        val garbage = ByteArray(PAGE_SIZE) { (it * 31 + 7).toByte() }
        for (page in pages / 2 until minOf(pages, pages / 2 + 3)) {
            file.seek(page.toLong() * PAGE_SIZE)
            file.write(garbage)
        }
    }
}

private fun destroyHeader(db: File) {
    if (!db.exists()) return
    RandomAccessFile(db, "rw").use { it.write(ByteArray(HEADER_SIZE) { 0x42 }) }
}
