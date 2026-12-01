package app.metime.android.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag

/** Taps on a card: only unavailable items react to a tap; a long press opens the menu when there is one. */
internal fun cardTaps(
    unavailableLabel: String?,
    deleteLabel: String?,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
): Modifier =
    when {
        deleteLabel != null ->
            Modifier.combinedClickable(
                onClickLabel = unavailableLabel,
                onLongClickLabel = deleteLabel,
                onLongClick = onLongPress,
                onClick = { if (unavailableLabel != null) onTap() },
            )
        unavailableLabel != null ->
            Modifier.clickable(
                onClickLabel = unavailableLabel,
                role = Role.Button,
                onClick = onTap,
            )
        else -> Modifier
    }

/** The card's long-press menu: Delete (feature 003 US6, research.md R10). */
@Composable
internal fun DeleteMenu(
    expanded: Boolean,
    label: String,
    onDismiss: () -> Unit,
    onDelete: () -> Unit,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        DropdownMenuItem(
            text = { Text(label) },
            leadingIcon = { Icon(Icons.Outlined.Delete, contentDescription = null) },
            onClick = {
                onDismiss()
                onDelete()
            },
            modifier = Modifier.semantics { testTag = "menu_delete" },
        )
    }
}
