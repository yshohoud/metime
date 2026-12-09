package app.metime.android.library

import android.content.res.Resources
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.RssFeed
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import app.metime.android.R
import app.metime.core.feed.FeedItem
import app.metime.core.library.model.ItemState

/**
 * Taps on a card: a tap opens the item, or explains why an unavailable one can't open (feature 004
 * FR-001, 002 FR-014); a long press opens the menu when there is one.
 */
internal fun cardTaps(
    tapLabel: String?,
    onTap: (() -> Unit)?,
    menuLabel: String?,
    onLongPress: () -> Unit,
): Modifier =
    when {
        menuLabel != null ->
            Modifier.combinedClickable(
                onClickLabel = tapLabel,
                onLongClickLabel = menuLabel,
                onLongClick = onLongPress,
                role = Role.Button.takeIf { onTap != null },
                onClick = { onTap?.invoke() },
            )
        onTap != null -> Modifier.clickable(onClickLabel = tapLabel, role = Role.Button, onClick = onTap)
        else -> Modifier
    }

/** What a tap, a long press and the screen reader do on a card. */
internal class CardInteraction(
    val tapLabel: String,
    val onTap: (() -> Unit)?,
    val menu: List<CardMenuAction>,
    val taps: Modifier,
)

/**
 * A card's interaction: a tap explains why an unavailable item can't open ([onUnavailable] is set
 * only then), otherwise opens it (FR-001); a long press opens the menu.
 */
@Suppress("LongParameterList") // Each is one of the card's actions, any of which may be missing.
internal fun cardInteraction(
    item: FeedItem,
    res: Resources,
    onUnavailable: ((FeedItem) -> Unit)?,
    onOpen: ((FeedItem) -> Unit)?,
    onMarkFinished: ((FeedItem, Boolean) -> Unit)?,
    onDelete: ((FeedItem) -> Unit)?,
    onLongPress: () -> Unit,
    shows: ShowCardActions? = null,
    /** Feature 006: "Add to playlist" (FR-010); never on a show (FR-014). */
    onAddToPlaylist: ((FeedItem) -> Unit)? = null,
): CardInteraction {
    val labels =
        CardMenuLabels(
            res.getString(R.string.mark_finished),
            res.getString(R.string.mark_not_finished),
            res.getString(R.string.delete_item),
        )
    // A show isn't finished as a whole: its episodes are (FR-004).
    val menu =
        cardMenuActions(
            item,
            labels,
            onMarkFinished.takeIf { item.show == null },
            onDelete,
            playlistMenuActions(item, res, onAddToPlaylist) + showMenuActions(item, res, shows),
        )
    val tapLabel = res.getString(if (onUnavailable != null) R.string.unavailable_action else R.string.open_item)
    val onTap: (() -> Unit)? =
        when {
            onUnavailable != null -> ({ onUnavailable(item) })
            onOpen != null -> ({ onOpen(item) })
            else -> null
        }
    val menuLabel = res.getString(R.string.card_actions).takeIf { menu.isNotEmpty() }
    val taps = cardTaps(tapLabel.takeIf { onTap != null }, onTap, menuLabel, onLongPress)
    return CardInteraction(tapLabel, onTap, menu, taps)
}

/** TalkBack: the tap and the menu's actions without a long press (FR-001, FR-028, FR-040). */
internal fun SemanticsPropertyReceiver.cardActions(interaction: CardInteraction) {
    interaction.onTap?.let { tap ->
        role = Role.Button
        onClick(interaction.tapLabel) {
            tap()
            true
        }
    }
    if (interaction.menu.isNotEmpty()) {
        customActions =
            interaction.menu.map { action ->
                CustomAccessibilityAction(action.label) {
                    action.run()
                    true
                }
            }
    }
}

/** One action on a card's menu, also offered to screen readers as a custom action. */
internal class CardMenuAction(
    val label: String,
    val icon: ImageVector,
    val tag: String,
    val run: () -> Unit,
)

/**
 * The card's menu actions for [item]: Mark as finished or not finished from its state (feature
 * 004 FR-040, FR-041), then Delete (feature 003 US6). A state from a newer version gets no mark action.
 */
internal fun cardMenuActions(
    item: FeedItem,
    labels: CardMenuLabels,
    onMarkFinished: ((FeedItem, Boolean) -> Unit)?,
    onDelete: ((FeedItem) -> Unit)?,
    /** Feature 005's actions, before Delete. */
    extra: List<CardMenuAction> = emptyList(),
): List<CardMenuAction> =
    buildList {
        if (onMarkFinished != null) {
            when (item.state) {
                ItemState.Unplayed, ItemState.InProgress ->
                    add(
                        CardMenuAction(labels.markFinished, Icons.Outlined.CheckCircle, "menu_mark_finished") {
                            onMarkFinished(item, true)
                        },
                    )
                ItemState.Finished ->
                    add(
                        CardMenuAction(
                            labels.markNotFinished,
                            Icons.Outlined.RadioButtonUnchecked,
                            "menu_mark_not_finished",
                        ) {
                            onMarkFinished(item, false)
                        },
                    )
                is ItemState.Unknown -> Unit
            }
        }
        addAll(extra)
        if (onDelete !=
            null
        ) {
            add(CardMenuAction(labels.delete, Icons.Outlined.Delete, "menu_delete") { onDelete(item) })
        }
    }

/** Feature 005: what a card does for shows and for pages that announce a feed. */
class ShowCardActions(
    val onMarkAllSeen: (FeedItem) -> Unit,
    val onSignIn: (FeedItem) -> Unit,
    val onFollow: (FeedItem) -> Unit,
)

/**
 * "Mark all as seen" on a show with new episodes (FR-004), "Sign in…" on one that needs it (FR-022),
 * and "Follow blog or podcast" on a saved page that announces a feed (scenario 5.3).
 */
private fun showMenuActions(
    item: FeedItem,
    res: Resources,
    shows: ShowCardActions?,
): List<CardMenuAction> {
    shows ?: return emptyList()
    val show = item.show
    return listOfNotNull(
        CardMenuAction(res.getString(R.string.menu_mark_all_seen), Icons.Outlined.DoneAll, "menu_mark_all_seen") {
            shows.onMarkAllSeen(item)
        }.takeIf { show != null && show.newCount > 0 },
        CardMenuAction(res.getString(R.string.menu_sign_in), Icons.Outlined.Lock, "menu_sign_in") {
            shows.onSignIn(item)
        }.takeIf { show?.needsSignIn == true },
        CardMenuAction(res.getString(R.string.menu_follow), Icons.Outlined.RssFeed, "menu_follow") {
            shows.onFollow(item)
        }.takeIf { show == null && item.followableFeed != null },
    )
}

/** Feature 006: "Add to playlist" on anything but a show (FR-010, FR-014). */
private fun playlistMenuActions(
    item: FeedItem,
    res: Resources,
    onAddToPlaylist: ((FeedItem) -> Unit)?,
): List<CardMenuAction> {
    if (onAddToPlaylist == null || item.show != null) return emptyList()
    return listOf(
        CardMenuAction(
            res.getString(R.string.add_to_playlist),
            Icons.AutoMirrored.Outlined.PlaylistAdd,
            "menu_add_to_playlist",
        ) { onAddToPlaylist(item) },
    )
}

internal class CardMenuLabels(
    val markFinished: String,
    val markNotFinished: String,
    val delete: String,
)

/** The card's long-press menu. */
@Composable
internal fun CardMenu(
    expanded: Boolean,
    actions: List<CardMenuAction>,
    onDismiss: () -> Unit,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        for (action in actions) {
            DropdownMenuItem(
                text = { Text(action.label) },
                leadingIcon = { Icon(action.icon, contentDescription = null) },
                onClick = {
                    onDismiss()
                    action.run()
                },
                modifier = Modifier.semantics { testTag = action.tag },
            )
        }
    }
}
