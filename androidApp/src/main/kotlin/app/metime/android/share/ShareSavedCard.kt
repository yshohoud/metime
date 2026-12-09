package app.metime.android.share

import android.content.res.Resources
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.metime.android.R
import app.metime.android.playlists.NameOutcome
import app.metime.android.playlists.PlaylistDestination
import app.metime.android.playlists.nameError
import app.metime.android.playlists.playlistCall
import app.metime.core.AppCore
import app.metime.core.playlists.PlaylistChoice
import app.metime.core.playlists.PlaylistCreateResult
import kotlinx.coroutines.flow.first

/**
 * Feature 006 (Story 3, research R8): "Saved to Me Time" with "Add to playlist", a card at the
 * bottom in the share sheet's place, in the same idiom as [ShareFailureCard]. It closes by itself;
 * any touch on it stops that ([onTouched]); a tap outside closes it.
 */
@Composable
fun ShareSavedCard(
    message: String,
    onAddToPlaylist: () -> Unit,
    onTouched: () -> Unit,
    onDismiss: () -> Unit,
) {
    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Surface(
            modifier =
                Modifier
                    .navigationBarsPadding()
                    .padding(16.dp)
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    // Seen before the button or the card handle it: never closes under the finger (FR-022).
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            onTouched()
                        }
                    }.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                        onTouched()
                    }.semantics { liveRegion = LiveRegionMode.Polite }
                    .testTag("share_saved_card"),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            shadowElevation = 6.dp,
        ) {
            Row(
                Modifier.padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                FilledTonalButton(onClick = onAddToPlaylist, modifier = Modifier.testTag("share_add_to_playlist")) {
                    Icon(Icons.AutoMirrored.Outlined.PlaylistAdd, contentDescription = null)
                    Text(stringResource(R.string.share_saved_add_to_playlist), Modifier.padding(start = 8.dp))
                }
            }
        }
    }
}

/**
 * A share still waiting in the inbox (the library was busy, research R8): the choice is recorded
 * with it and applied when it's saved, or added at once if it was saved meanwhile.
 */
internal class QueuedShareDestination(
    private val core: AppCore,
    private val entryId: String,
    private val res: Resources,
) : PlaylistDestination {
    override suspend fun choices(): List<PlaylistChoice> =
        playlistCall { core.playlists.list().first() }
            .orEmpty()
            .map { PlaylistChoice(it.id, it.name, contains = false) }

    override suspend fun add(choice: PlaylistChoice): String = chosen(choice.id, choice.name)

    override suspend fun create(name: String): NameOutcome =
        when (val result = playlistCall { core.playlists.create(name) }) {
            is PlaylistCreateResult.Created -> NameOutcome.Done(chosen(result.playlistId, result.name))
            else -> NameOutcome.Refused(nameError(res, result))
        }

    private suspend fun chosen(
        playlistId: String,
        name: String,
    ): String =
        if (playlistCall { core.capture.choosePlaylists(entryId, listOf(playlistId)) } == true) {
            res.getString(R.string.added_to_playlist, name)
        } else {
            res.getString(R.string.playlist_change_failed)
        }
}
