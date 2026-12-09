package app.metime.android.shows

import android.content.Context
import android.content.res.Resources
import android.net.Uri
import android.text.format.DateUtils
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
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
import app.metime.android.R
import app.metime.android.open.Browsers
import app.metime.android.theme.Tokens
import app.metime.core.library.model.ItemState
import app.metime.core.shows.Episode

/** One action on an episode's menu, also offered to TalkBack. */
private class EpisodeAction(
    val label: String,
    val icon: ImageVector,
    val tag: String,
    val run: () -> Unit,
)

/**
 * One episode or post in a show's list (feature 005 T084, FR-030): title, date, length, a "new" dot
 * and how far it was played. A tap plays it, or opens a post in the reader; a long press (or the
 * screen reader's actions) marks it finished, shows an episode's notes, or opens it on the web.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun EpisodeRow(
    episode: Episode,
    isBlog: Boolean,
    onPlay: () -> Unit,
    onFinished: (Boolean) -> Unit,
    /** A playable episode's notes in the reader; null without any. */
    onNotes: (() -> Unit)?,
    /** Feature 006: "Add to playlist" (FR-010); null where playlists are off. */
    onAddToPlaylist: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val finished = episode.state == ItemState.Finished
    var menu by remember(episode.id) { mutableStateOf(false) }
    val details = details(context, episode, finished)
    val label = label(LocalResources.current, episode, isBlog, details)
    val actions = actions(context, episode, finished, onFinished, onNotes, onAddToPlaylist)
    Box {
        Row(
            Modifier
                .fillMaxWidth()
                .combinedClickable(onClick = onPlay, onLongClick = { menu = true })
                .padding(horizontal = Tokens.Spacing.m, vertical = Tokens.Spacing.s)
                .clearAndSetSemantics {
                    contentDescription = label
                    role = Role.Button
                    testTag = "episode_${episode.id}"
                    onClick {
                        onPlay()
                        true
                    }
                    customActions =
                        actions.map { action ->
                            CustomAccessibilityAction(action.label) {
                                action.run()
                                true
                            }
                        }
                },
            horizontalArrangement = Arrangement.spacedBy(Tokens.Spacing.s),
        ) { EpisodeContent(episode, finished, details) }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            for (action in actions) {
                DropdownMenuItem(
                    text = { Text(action.label) },
                    leadingIcon = { Icon(action.icon, null) },
                    onClick = {
                        menu = false
                        action.run()
                    },
                    modifier = Modifier.testTag(action.tag),
                )
            }
        }
    }
}

@Composable
private fun RowScope.EpisodeContent(
    episode: Episode,
    finished: Boolean,
    details: String,
) {
    Box(
        Modifier
            .padding(top = 6.dp)
            .size(8.dp)
            .background(if (episode.isNew) MaterialTheme.colorScheme.primary else Color.Transparent, CircleShape),
    )
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Tokens.Spacing.xxs)) {
        Text(
            episode.title,
            style = MaterialTheme.typography.titleMedium,
            color = with(MaterialTheme.colorScheme) { if (finished) onSurfaceVariant else onSurface },
        )
        episode.summary?.takeIf { it.isNotEmpty() }?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (episode.isPlayable) {
        Icon(
            if (finished) Icons.Outlined.CheckCircle else Icons.Outlined.PlayCircle,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.align(Alignment.CenterVertically).size(28.dp),
        )
    }
}

/** "New, <title>, <details>", then "Post" or "No audio file" when it doesn't play. */
private fun label(
    res: Resources,
    episode: Episode,
    isBlog: Boolean,
    details: String,
): String =
    listOfNotNull(
        res.getString(R.string.episode_new).takeIf { episode.isNew },
        episode.title,
        details.takeIf { it.isNotEmpty() },
        when {
            episode.isPlayable -> null
            isBlog -> res.getString(R.string.episode_post)
            else -> res.getString(R.string.episode_no_file)
        },
    ).joinToString(", ")

/** Mark as (not) finished, then the notes and the web page when there are any. */
private fun actions(
    context: Context,
    episode: Episode,
    finished: Boolean,
    onFinished: (Boolean) -> Unit,
    onNotes: (() -> Unit)?,
    onAddToPlaylist: (() -> Unit)?,
): List<EpisodeAction> {
    val res = context.resources
    val web = episode.webUrl
    return listOfNotNull(
        EpisodeAction(
            res.getString(if (finished) R.string.mark_not_finished else R.string.mark_finished),
            if (finished) Icons.Outlined.RadioButtonUnchecked else Icons.Outlined.CheckCircle,
            "episode_mark",
        ) { onFinished(!finished) },
        onNotes?.let {
            EpisodeAction(
                res.getString(R.string.episode_notes),
                Icons.AutoMirrored.Outlined.Article,
                "episode_notes",
                it,
            )
        },
        web?.let {
            EpisodeAction(
                res.getString(R.string.episode_open_browser),
                Icons.Outlined.OpenInBrowser,
                "episode_browser",
            ) {
                Browsers.open(context, Uri.parse(it))
            }
        },
        onAddToPlaylist?.let {
            EpisodeAction(
                res.getString(R.string.add_to_playlist),
                Icons.AutoMirrored.Outlined.PlaylistAdd,
                "episode_add_to_playlist",
                it,
            )
        },
    )
}

/** "12 Mar · 45 min · 10 min left" or "… · Finished". */
private fun details(
    context: Context,
    episode: Episode,
    finished: Boolean,
): String =
    buildList {
        val res = context.resources
        episode.publishedAt?.let {
            add(DateUtils.formatDateTime(context, it, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH))
        }
        val length = episode.durationSeconds?.takeIf { it > 0 }
        length?.let { add(ShowText.minutes(res, it)) }
        // Kept because it was used; the feed dropped it (FR-061).
        if (!episode.inFeed) add(res.getString(R.string.episode_not_in_feed))
        if (finished) {
            add(res.getString(R.string.episode_finished))
        } else if (episode.progressSeconds > 0 && length != null && length > episode.progressSeconds) {
            add(res.getString(R.string.episode_left, ShowText.minutes(res, length - episode.progressSeconds)))
        }
    }.joinToString(" · ")
