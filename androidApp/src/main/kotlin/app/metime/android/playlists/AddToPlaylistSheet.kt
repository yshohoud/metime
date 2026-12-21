package app.metime.android.playlists

import android.content.res.Resources
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.metime.android.R
import app.metime.android.theme.Tokens
import app.metime.core.AppCore
import app.metime.core.playlists.PlaylistAddResult
import app.metime.core.playlists.PlaylistChoice
import app.metime.core.playlists.PlaylistCreateResult
import app.metime.core.playlists.PlaylistTarget
import kotlinx.coroutines.launch

/**
 * "Add to playlist" (FR-010, FR-011): the playlists, most recently changed first, marking those that
 * already hold [target], and "New playlist". [onDone] gets the message to show briefly ("Added to
 * Commute", "Already in Commute", or why it failed), or null when the sheet was dismissed.
 */
@Composable
fun AddToPlaylistSheet(
    core: AppCore,
    target: PlaylistTarget,
    onDone: (message: String?) -> Unit,
) {
    val res = LocalResources.current
    PlaylistChooser(remember(core, target) { TargetDestination(core, target, res) }, onDone)
}

/** Where a chosen playlist's add goes: an item or episode, or a share still waiting (research R8). */
internal interface PlaylistDestination {
    /** The playlists, marking those that already hold it. */
    suspend fun choices(): List<PlaylistChoice>

    /** Adds it to [choice]; the message to show. */
    suspend fun add(choice: PlaylistChoice): String

    /** Makes a playlist named [name] holding it: the message to show, or why the name is refused. */
    suspend fun create(name: String): NameOutcome
}

internal sealed interface NameOutcome {
    data class Done(
        val message: String,
    ) : NameOutcome

    data class Refused(
        val message: String,
    ) : NameOutcome
}

/** An item or episode in the library. */
internal class TargetDestination(
    private val core: AppCore,
    private val target: PlaylistTarget,
    private val res: Resources,
) : PlaylistDestination {
    override suspend fun choices() = playlistCall { core.playlists.choices(target) }.orEmpty()

    override suspend fun add(choice: PlaylistChoice) =
        addMessage(
            res,
            playlistCall {
                core.playlists.add(choice.id, target)
            },
        )

    override suspend fun create(name: String): NameOutcome =
        when (val result = playlistCall { core.playlists.createAndAdd(name, target) }) {
            is PlaylistCreateResult.Created -> NameOutcome.Done(res.getString(R.string.added_to_playlist, result.name))
            PlaylistCreateResult.NotAddable -> NameOutcome.Done(res.getString(R.string.playlist_not_addable))
            else -> NameOutcome.Refused(nameError(res, result))
        }
}

/** The playlists, and "New playlist" (which opens first when there are none). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlaylistChooser(
    destination: PlaylistDestination,
    onDone: (message: String?) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var choices by remember(destination) { mutableStateOf<List<PlaylistChoice>?>(null) }
    var naming by remember(destination) { mutableStateOf(false) }
    LaunchedEffect(destination) {
        choices = destination.choices()
        // With no playlist yet, the sheet starts at naming the first one.
        if (choices.isNullOrEmpty()) naming = true
    }
    val loaded = choices ?: return
    if (naming) {
        PlaylistNameDialog(
            title = stringResource(R.string.playlist_new),
            confirm = stringResource(R.string.playlist_create),
            initial = "",
            submit = { name ->
                when (val outcome = destination.create(name)) {
                    is NameOutcome.Done -> {
                        onDone(outcome.message)
                        null
                    }
                    is NameOutcome.Refused -> outcome.message
                }
            },
            onDismiss = { if (loaded.isEmpty()) onDone(null) else naming = false },
        )
        return
    }
    ModalBottomSheet(
        onDismissRequest = { onDone(null) },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        modifier = Modifier.testTag("add_to_playlist_sheet"),
        // The content pads itself for the navigation bar; Material's insets padding would end the
        // sheet above the gesture bar, leaving a sliver of backdrop there too short to tap (API 35+).
        contentWindowInsets = { WindowInsets(0) },
    ) {
        Column(Modifier.navigationBarsPadding().padding(bottom = Tokens.Spacing.m)) {
            Text(
                stringResource(R.string.add_to_playlist_title),
                style = MaterialTheme.typography.titleLarge,
                modifier =
                    Modifier
                        .padding(horizontal = Tokens.Spacing.l, vertical = Tokens.Spacing.s)
                        .semantics { heading() },
            )
            SheetRow(
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = stringResource(R.string.playlist_new),
                tag = "add_to_playlist_new",
                onClick = { naming = true },
            )
            ChoiceRows(loaded) { choice -> scope.launch { onDone(destination.add(choice)) } }
        }
    }
}

/** The playlists to add to, marking those that already hold the target. */
@Composable
private fun ChoiceRows(
    choices: List<PlaylistChoice>,
    onChoose: (PlaylistChoice) -> Unit,
) {
    val contains = stringResource(R.string.add_to_playlist_contains)
    LazyColumn(Modifier.heightIn(max = 420.dp)) {
        items(choices, key = { it.id }) { choice ->
            SheetRow(
                icon = {
                    Icon(
                        if (choice.contains) Icons.Filled.Check else Icons.AutoMirrored.Outlined.PlaylistAdd,
                        contentDescription = null,
                    )
                },
                text = choice.name,
                tag = "add_to_playlist_${choice.id}",
                state = contains.takeIf { choice.contains },
                onClick = { onChoose(choice) },
            )
        }
    }
}

@Composable
private fun SheetRow(
    icon: @Composable () -> Unit,
    text: String,
    tag: String,
    onClick: () -> Unit,
    state: String? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = Tokens.Spacing.l)
            .semantics(mergeDescendants = true) { state?.let { stateDescription = it } }
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Tokens.Spacing.m),
    ) {
        icon()
        Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        state?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** What adding says, briefly (FR-011, FR-013). */
internal fun addMessage(
    res: Resources,
    result: PlaylistAddResult?,
): String =
    when (result) {
        is PlaylistAddResult.Added -> res.getString(R.string.added_to_playlist, result.name)
        is PlaylistAddResult.AlreadyThere -> res.getString(R.string.already_in_playlist, result.name)
        is PlaylistAddResult.Full -> res.getString(R.string.playlist_full, result.limit)
        PlaylistAddResult.NotAddable -> res.getString(R.string.playlist_not_addable)
        PlaylistAddResult.NotFound, is PlaylistAddResult.Failed, null -> res.getString(R.string.playlist_change_failed)
    }

/** The name dialog's message for a refused name, or a failure. */
internal fun nameError(
    res: Resources,
    result: PlaylistCreateResult?,
): String =
    when (result) {
        PlaylistCreateResult.NameEmpty -> res.getString(R.string.playlist_name_empty)
        PlaylistCreateResult.NameTooLong -> res.getString(R.string.playlist_name_too_long)
        PlaylistCreateResult.NameTaken -> res.getString(R.string.playlist_name_taken)
        else -> res.getString(R.string.playlist_change_failed)
    }
