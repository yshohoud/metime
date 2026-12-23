package app.metime.android.player

import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Forward30
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.OndemandVideo
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import app.metime.android.R
import app.metime.android.shows.ShowText
import app.metime.android.theme.Tokens
import app.metime.core.shows.MediaKind
import coil3.ImageLoader
import coil3.compose.AsyncImage
import java.io.File

/** The session's picture loader (public hosts only), for show and episode artwork. */
val LocalPictureLoader = compositionLocalOf<ImageLoader?> { null }

/** A show's or episode's picture, square, through the app's picture pipeline; a glyph when there's none. */
@Composable
fun PlayerArtwork(
    address: String?,
    size: Dp,
    /** A person's photo: a tall one keeps its top, where the face is. */
    isPhoto: Boolean = false,
) {
    Box(
        Modifier
            .size(size)
            .clip(RoundedCornerShape(Tokens.Radius.s))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Outlined.GraphicEq, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        val loader = LocalPictureLoader.current
        if (address != null && loader != null) {
            // A kept picture is a file path; anything else is a web address the loader checks.
            val model: Any = if (address.startsWith("/")) File(address) else address
            AsyncImage(
                model = model,
                imageLoader = loader,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alignment = if (isPhoto) Alignment.TopCenter else Alignment.Center,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/**
 * The episode playing, above the navigation bar (feature 005 T086, FR-042): artwork, titles,
 * play/pause and skip forward. A tap opens the full player; TalkBack offers Stop as an action.
 */
@Composable
fun MiniPlayer(
    player: EpisodePlayer,
    onExpand: () -> Unit,
) {
    val current by player.current.collectAsState()
    val playing by player.isPlaying.collectAsState()
    val episode = current ?: return
    val stop = stringResource(R.string.player_stop)
    Surface(tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth().testTag("mini_player")) {
        Row(
            Modifier
                .padding(horizontal = Tokens.Spacing.s, vertical = Tokens.Spacing.xs)
                .semantics {
                    customActions =
                        listOf(
                            CustomAccessibilityAction(stop) {
                                player.stop()
                                true
                            },
                        )
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Tokens.Spacing.s),
        ) {
            Row(
                Modifier
                    .weight(1f)
                    .clickable(onClickLabel = stringResource(R.string.player_open), onClick = onExpand)
                    .semantics { contentDescription = "${episode.title}, ${episode.showTitle}" }
                    .testTag("mini_player_open"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Tokens.Spacing.s),
            ) {
                PlayerArtwork(episode.artworkUrl, 40.dp, episode.artworkIsPhoto)
                Column(Modifier.weight(1f)) {
                    Text(
                        episode.title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        episode.showTitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            IconButton(onClick = player::togglePlay, Modifier.testTag("mini_player_play")) {
                Icon(
                    if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    stringResource(if (playing) R.string.player_pause else R.string.player_play),
                )
            }
            IconButton(onClick = { player.skip(FORWARD_SECONDS) }) {
                Icon(Icons.Filled.Forward30, stringResource(R.string.player_forward_30))
            }
        }
    }
}

/**
 * The full player (feature 005 T086, FR-042): artwork, titles, a scrubber with elapsed and remaining
 * time, back 15 s and forward 30 s, play/pause, speed, Stop and "Mark as finished". Every control
 * has a TalkBack label; text follows the font size.
 */
@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FullPlayerSheet(
    player: EpisodePlayer,
    onDismiss: () -> Unit,
) {
    val current by player.current.collectAsState()
    val episode = current
    // The episode ended or was stopped while the sheet was up.
    LaunchedEffect(episode == null) { if (episode == null) onDismiss() }
    episode ?: return
    val large = LocalDensity.current.fontScale >= LARGE_TEXT
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        modifier = Modifier.testTag("full_player"),
        // The content pads itself for the navigation bar; Material's insets padding would end the
        // sheet above the gesture bar, leaving a sliver of backdrop there too short to tap (API 35+).
        contentWindowInsets = { WindowInsets(0) },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(Tokens.Spacing.m),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Tokens.Spacing.l),
        ) {
            PlayerArtwork(episode.artworkUrl, if (large) 160.dp else 280.dp, episode.artworkIsPhoto)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(episode.title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                Text(
                    episode.showTitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Scrubber(player)
            Controls(player)
            if (episode.kind == MediaKind.VIDEO) ShowVideoButton(player, onDismiss)
            HorizontalDivider()
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Speed(player)
                TextButton(onClick = {
                    player.stop()
                    onDismiss()
                }, Modifier.testTag("player_stop")) {
                    Icon(Icons.Outlined.StopCircle, null)
                    Text(stringResource(R.string.player_stop), Modifier.padding(start = Tokens.Spacing.xxs))
                }
                TextButton(onClick = {
                    player.markFinished()
                    onDismiss()
                }, Modifier.testTag("player_mark_finished")) {
                    Icon(Icons.Outlined.CheckCircle, null)
                    Text(stringResource(R.string.player_mark_finished), Modifier.padding(start = Tokens.Spacing.xxs))
                }
            }
        }
    }
}

/** The video's picture again, after it was closed (T099 review, as on iOS). */
@Composable
private fun ShowVideoButton(
    player: EpisodePlayer,
    onDismiss: () -> Unit,
) {
    TextButton(onClick = {
        onDismiss()
        player.showVideo(true)
    }, Modifier.testTag("player_show_video")) {
        Icon(Icons.Outlined.OndemandVideo, null)
        Text(stringResource(R.string.player_show_video), Modifier.padding(start = Tokens.Spacing.xxs))
    }
}

@Composable
private fun Scrubber(player: EpisodePlayer) {
    val position by player.position.collectAsState()
    val duration by player.duration.collectAsState()
    // The scrubber's place while it's being dragged, so ticks don't fight the finger.
    var scrubbing by remember { mutableStateOf<Float?>(null) }
    val length = (duration ?: 0.0).coerceAtLeast(1.0).toFloat()
    val shown = scrubbing ?: position.toFloat().coerceAtMost(length)
    val label = stringResource(R.string.player_position)
    Column(Modifier.fillMaxWidth()) {
        Slider(
            value = shown,
            onValueChange = { scrubbing = it },
            onValueChangeFinished = {
                scrubbing?.let { player.seek(it.toDouble()) }
                scrubbing = null
            },
            valueRange = 0f..length,
            enabled = duration != null,
            modifier =
                Modifier.semantics {
                    contentDescription = label
                    stateDescription = ShowText.clock(shown.toDouble())
                },
        )
        Row(Modifier.fillMaxWidth()) {
            Text(ShowText.clock(shown.toDouble()), style = MaterialTheme.typography.labelMedium)
            Box(Modifier.weight(1f))
            Text("-" + ShowText.clock((length - shown).toDouble()), style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun Controls(player: EpisodePlayer) {
    val playing by player.isPlaying.collectAsState()
    Row(
        horizontalArrangement = Arrangement.spacedBy(Tokens.Spacing.xl),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = { player.skip(-BACK_SECONDS) }) {
            SkipBackIcon(36.dp)
        }
        IconButton(onClick = player::togglePlay, Modifier.size(72.dp).testTag("player_play")) {
            Icon(
                if (playing) Icons.Filled.PauseCircle else Icons.Filled.PlayCircle,
                stringResource(if (playing) R.string.player_pause else R.string.player_play),
                Modifier.size(72.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
        IconButton(onClick = { player.skip(FORWARD_SECONDS) }) {
            Icon(Icons.Filled.Forward30, stringResource(R.string.player_forward_30), Modifier.size(36.dp))
        }
    }
}

/**
 * The replay arrow with "15" in it, like the forward button's "30": Material has no 15-second icon.
 * TalkBack reads only the label, not the number again.
 */
@Composable
internal fun SkipBackIcon(size: Dp) {
    Box(contentAlignment = Alignment.Center) {
        Icon(Icons.Filled.Replay, stringResource(R.string.player_back_15), Modifier.size(size))
        // Sized to the icon, not the user's text size, so it stays inside the arrow as the "30" does:
        // the line height too, or a large font scale pushes the number down out of the circle.
        val fontSize = with(LocalDensity.current) { (size * SKIP_LABEL_SCALE).toSp() }
        Text(
            BACK_SECONDS.toInt().toString(),
            style =
                LocalTextStyle.current.copy(
                    fontSize = fontSize,
                    lineHeight = fontSize,
                    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both),
                    fontWeight = FontWeight.Bold,
                ),
            color = LocalContentColor.current,
            modifier = Modifier.padding(top = size * SKIP_LABEL_DROP).semantics { hideFromAccessibility() },
        )
    }
}

@Composable
private fun Speed(player: EpisodePlayer) {
    val rate by player.rate.collectAsState()
    var open by remember { mutableStateOf(false) }
    val label = stringResource(R.string.player_speed)
    val value = rateText(rate)
    Box {
        TextButton(
            onClick = { open = true },
            modifier =
                Modifier.semantics {
                    contentDescription = label
                    stateDescription = value
                },
        ) { Text(value) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (option in EpisodePlayer.rates) {
                DropdownMenuItem(text = { Text(rateText(option)) }, onClick = {
                    open = false
                    player.setRate(option)
                })
            }
        }
    }
}

@Composable
private fun rateText(rate: Float): String {
    val number = if (rate == rate.toInt().toFloat()) rate.toInt().toString() else rate.toString()
    return stringResource(R.string.player_rate, number)
}

/** A video episode full screen, with the player's own controls (scenario 1.10). */
@OptIn(UnstableApi::class)
@Composable
fun VideoPlayer(
    player: EpisodePlayer,
    onClose: () -> Unit,
) {
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black).testTag("video_player")) {
            AndroidView(
                factory = { context ->
                    PlayerView(context).apply {
                        this.player = player.player
                        useController = true
                    }
                },
                onRelease = { it.player = null },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

private val FORWARD_SECONDS = EpisodePlayer.PLAYER_SKIP_FORWARD_SECONDS.toDouble()
private val BACK_SECONDS = EpisodePlayer.PLAYER_SKIP_BACK_SECONDS.toDouble()
private const val SKIP_LABEL_SCALE = 0.26f
private const val SKIP_LABEL_DROP = 0.1f
private const val LARGE_TEXT = 1.5f
