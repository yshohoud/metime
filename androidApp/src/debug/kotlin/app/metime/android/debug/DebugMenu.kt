package app.metime.android.debug

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.metime.android.MeTimeApplication
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.text.NumberFormat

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

/**
 * Library actions replace files and restart the core. This dialog reports what the reopened
 * library actually holds, or the error.
 */
@Composable
fun DebugResultDialog() {
    val result by DebugResults.message.collectAsState()
    val message = result ?: return
    AlertDialog(
        onDismissRequest = { DebugResults.clear() },
        modifier = Modifier.testTag("debug_result"),
        title = { Text(message.title) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { Text(message.body) } },
        confirmButton = { TextButton(onClick = { DebugResults.clear() }) { Text("OK") } },
    )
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
                LastCaptureRow(app)
                HorizontalDivider()
                OverrideSwitches(context, app)
                HorizontalDivider()
                StartupSimulations(context, app, onClose)
                HorizontalDivider()
                LibraryActions(context, app, onClose)
            }
        }
    }
}

/** Feature 003 T084 (quickstart scenario 7): what the last share was recognised as; never its link or title. */
@Composable
private fun LastCaptureRow(app: MeTimeApplication) {
    var summary by remember { mutableStateOf("None yet") }
    LaunchedEffect(Unit) {
        app.session.value.launch {
            summary =
                capture.lastCapture()?.let {
                    "Source ${it.source}, kind ${it.kind}, shared from ${it.sharingApp ?: "unknown"} " +
                        "(${it.basis ?: "-"}), picture from ${it.pictureStep ?: "none yet"}"
                } ?: "None yet"
        }
    }
    ListItem(
        headlineContent = { Text("Last capture") },
        supportingContent = { Text(summary) },
        modifier = Modifier.testTag("debug_last_capture"),
    )
}

@Composable
private fun OverrideSwitches(
    context: Context,
    app: MeTimeApplication,
) {
    var offset by remember { mutableStateOf(DebugSettings.clockOffsetHours(context)) }
    var failMigration by remember { mutableStateOf(DebugSettings.simulateMigrationFailure(context)) }
    ToggleRow(
        label = "Move clock forward 25 hours",
        detail = "Current offset: $offset h.",
        checked = offset != 0L,
    ) {
        offset = if (it) HOURS_PAST_RESTORE_WINDOW else 0
        DebugSettings.setClockOffsetHours(context, offset)
        app.restartCore()
    }
    ToggleRow(
        label = "Simulate migration failure",
        detail = "Restarts the core with a schema whose migration fails.",
        checked = failMigration,
    ) {
        failMigration = it
        DebugSettings.setSimulateMigrationFailure(context, it)
        app.restartCore()
    }
}

/** A list row that is itself the switch, so screen readers announce its label and state together. */
@Composable
private fun ToggleRow(
    label: String,
    detail: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    ListItem(
        headlineContent = { Text(label) },
        supportingContent = { Text(detail) },
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
        modifier = Modifier.toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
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
            trailingContent = { if (simulated == name) Text("Selected") },
            modifier =
                Modifier.selectable(selected = simulated == name, role = Role.RadioButton) {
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
        onClose()
        runLibraryAction(app, "Sample library loaded") { copySampleLibrary(context) }
    }
    Action("Add sample item") {
        onClose()
        addSampleItem(app)
    }
    Action("Corrupt library (damage a page range)") {
        onClose()
        runLibraryAction(app, title = null) { damagePages(libraryFile(context)) }
    }
    Action("Destroy library (overwrite the header)") {
        onClose()
        runLibraryAction(app, title = null) { destroyHeader(libraryFile(context)) }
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

/**
 * Restarts the core with [change] applied while it is closed, off the main thread. With a [title],
 * reports the reopened library's counts once startup finishes; damage actions show the app's own
 * repair message instead. Failures are always reported, never swallowed (Constitution XI).
 */
private fun runLibraryAction(
    app: MeTimeApplication,
    title: String?,
    change: () -> Unit,
) {
    app.appScope.launch {
        val failure = app.restartCore(change).await()
        if (failure != null) {
            DebugResults.show("Debug action failed", failure.message ?: failure::class.simpleName.orEmpty())
            return@launch
        }
        if (title == null) return@launch
        val session = app.session.value
        session.awaitStarted()
        if (!session.core.isLibraryOpen) {
            DebugResults.show("Debug action failed", "The library didn't open after the change.")
            return@launch
        }
        val counts = session.core.libraryCounts()
        val number = NumberFormat.getIntegerInstance()
        DebugResults.show(
            title,
            "The library now holds ${number.format(
                counts.items,
            )} items, ${number.format(counts.playlists)} playlists " +
                "and ${number.format(counts.notes)} notes.",
        )
    }
}

/** The latest debug action result, shown by [DebugResultDialog]. */
internal object DebugResults {
    data class Message(
        val title: String,
        val body: String,
    )

    private val state = MutableStateFlow<Message?>(null)
    val message: StateFlow<Message?> = state.asStateFlow()

    fun show(
        title: String,
        body: String,
    ) {
        state.value = Message(title, body)
    }

    fun clear() {
        state.value = null
    }
}

private const val HOURS_PAST_RESTORE_WINDOW = 25L
