package app.metime.android.playlists

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material.icons.outlined.VerticalAlignBottom
import androidx.compose.material.icons.outlined.VerticalAlignTop
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.metime.android.R
import app.metime.android.library.CardText
import app.metime.android.player.PlayerArtwork
import app.metime.android.theme.Tokens
import app.metime.core.feed.ItemLength
import app.metime.core.playlists.EntryTarget
import app.metime.core.playlists.PlaylistEntryInfo

@Suppress("LongParameterList") // The list's state and its callbacks, each named at the call.
internal fun LazyListScope.entryItems(
    list: List<PlaylistEntryInfo>,
    count: Int,
    playingEntry: String?,
    actions: EntryActions,
    dragging: String?,
    dragTranslation: (String) -> Float,
    onDragStart: (PlaylistEntryInfo) -> Unit,
    onDrag: (PlaylistEntryInfo, Float) -> Unit,
    onDragEnd: (PlaylistEntryInfo) -> Unit,
    onDragStopped: (PlaylistEntryInfo) -> Unit,
) {
    itemsIndexed(list, key = { _, entry -> entry.id }) { index, entry ->
        EntryRow(
            entry = entry,
            index = index,
            count = maxOf(count, list.size),
            isPlaying = entry.id == playingEntry,
            actions = actions,
            // The last entry of the whole playlist, loaded or not (FR-030).
            last = maxOf(count, list.size) - 1,
            lifted = dragging == entry.id,
            modifier =
                if (dragging == entry.id) {
                    Modifier.zIndex(1f).graphicsLayer {
                        translationY = dragTranslation(entry.id)
                        shadowElevation = PLAYLIST_LIFTED_ELEVATION.toPx()
                    }
                } else {
                    Modifier.animateItem()
                },
            dragHandle =
                Modifier.pointerInput(entry.id) {
                    try {
                        detectDragGesturesAfterLongPress(
                            onDragStart = { onDragStart(entry) },
                            onDrag = { change, amount ->
                                change.consume()
                                onDrag(entry, amount.y)
                            },
                            onDragEnd = { onDragEnd(entry) },
                            onDragCancel = { onDragStopped(entry) },
                        )
                    } finally {
                        // The row left the screen mid-drag: nothing stays lifted.
                        onDragStopped(entry)
                    }
                },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Suppress("LongParameterList", "LongMethod") // One row: its entry, place, state and actions.
@Composable
internal fun EntryRow(
    entry: PlaylistEntryInfo,
    index: Int,
    count: Int,
    isPlaying: Boolean,
    actions: EntryActions,
    last: Int,
    modifier: Modifier,
    dragHandle: Modifier,
    lifted: Boolean = false,
) {
    val res = LocalResources.current
    var menu by remember(entry.id) { mutableStateOf(false) }
    val title = entryTitle(res, entry)
    val subtitle = entrySubtitle(res, entry)
    val finished = stringResource(R.string.playlist_finished)
    val position = stringResource(R.string.playlist_entry_position, index + 1, count)
    val menuActions =
        buildList {
            add(
                RowAction(
                    stringResource(R.string.playlist_play_from_here),
                    Icons.Outlined.PlayCircle,
                    "menu_play_from_here",
                ) {
                    actions.playFrom(entry)
                },
            )
            if (index > 0) {
                add(
                    RowAction(
                        stringResource(R.string.playlist_move_up),
                        Icons.Outlined.KeyboardArrowUp,
                        "menu_move_up",
                    ) {
                        actions.move(
                            entry,
                            index - 1,
                        )
                    },
                )
                add(
                    RowAction(
                        stringResource(R.string.playlist_move_top),
                        Icons.Outlined.VerticalAlignTop,
                        "menu_move_top",
                    ) {
                        actions.move(entry, 0)
                    },
                )
            }
            if (index < last) {
                add(
                    RowAction(
                        stringResource(R.string.playlist_move_down),
                        Icons.Outlined.KeyboardArrowDown,
                        "menu_move_down",
                    ) {
                        actions.move(
                            entry,
                            index + 1,
                        )
                    },
                )
                add(
                    RowAction(
                        stringResource(R.string.playlist_move_bottom),
                        Icons.Outlined.VerticalAlignBottom,
                        "menu_move_bottom",
                    ) {
                        actions.move(entry, last)
                    },
                )
            }
            add(
                RowAction(stringResource(R.string.playlist_remove), Icons.Outlined.RemoveCircleOutline, "menu_remove") {
                    actions.remove(entry)
                },
            )
        }
    val label = listOfNotNull(title, subtitle, finished.takeIf { entry.isFinished }, position).joinToString(", ")
    Box(modifier) {
        // The handle sits outside the row's press-and-hold (its menu), so holding the handle drags.
        Row(
            Modifier
                .fillMaxWidth()
                .background(
                    when {
                        lifted -> MaterialTheme.colorScheme.surfaceContainerHighest
                        isPlaying -> MaterialTheme.colorScheme.secondaryContainer
                        else -> MaterialTheme.colorScheme.surface
                    },
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier
                    .weight(1f)
                    .combinedClickable(onClick = { actions.playFrom(entry) }, onLongClick = { menu = true })
                    .padding(horizontal = Tokens.Spacing.m, vertical = Tokens.Spacing.xs)
                    .clearAndSetSemantics {
                        contentDescription = label
                        role = Role.Button
                        testTag = "playlist_entry_${entry.id}"
                        onClick(res.getString(R.string.playlist_play_from_here)) {
                            actions.playFrom(entry)
                            true
                        }
                        customActions =
                            menuActions.drop(1).map { action ->
                                CustomAccessibilityAction(action.label) {
                                    action.run()
                                    true
                                }
                            }
                    },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Tokens.Spacing.m),
            ) {
                PlayerArtwork(entryPicture(entry), 56.dp)
                Column(Modifier.weight(1f)) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Tokens.Spacing.xxs),
                    ) {
                        if (entry.isFinished) {
                            Icon(
                                Icons.Filled.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        Text(
                            subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Icon(
                Icons.Filled.DragHandle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = dragHandle.padding(Tokens.Spacing.m).testTag("playlist_drag_${entry.id}"),
            )
        }
        RowMenu(menu, menuActions) { menu = false }
    }
}

internal fun entryTitle(
    res: android.content.res.Resources,
    entry: PlaylistEntryInfo,
): String =
    when (val target = entry.target) {
        is EntryTarget.Item -> CardText.title(res, target.item)
        is EntryTarget.Episode -> target.episode.title
    }

private fun entrySubtitle(
    res: android.content.res.Resources,
    entry: PlaylistEntryInfo,
): String =
    when (val target = entry.target) {
        is EntryTarget.Item ->
            listOfNotNull(
                CardText.source(res, target.item.source.icon),
                target.item.length?.let { CardText.badge(res, it) },
            ).joinToString(" · ")
        is EntryTarget.Episode ->
            listOfNotNull(
                target.showTitle,
                target.episode.durationSeconds
                    ?.takeIf { it > 0 }
                    ?.let { CardText.badge(res, ItemLength.Duration(it)) },
            ).joinToString(" · ")
    }

private fun entryPicture(entry: PlaylistEntryInfo): String? =
    when (val target = entry.target) {
        is EntryTarget.Item -> target.item.keptPicturePath ?: target.item.pictureAddress
        is EntryTarget.Episode -> target.pictureAddress
    }

/** How far a held entry lifts off the list. */
private val PLAYLIST_LIFTED_ELEVATION = 8.dp
