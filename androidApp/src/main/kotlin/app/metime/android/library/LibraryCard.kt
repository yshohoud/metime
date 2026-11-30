package app.metime.android.library

import android.graphics.Bitmap
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.StickyNote2
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.metime.android.R
import app.metime.android.theme.LocalDarkTheme
import app.metime.android.theme.LocalReduceMotion
import app.metime.android.theme.Tokens
import app.metime.core.color.CardColors
import app.metime.core.color.ContentPalettes
import app.metime.core.feed.FeedAvailability
import app.metime.core.feed.FeedItem
import app.metime.core.feed.Progress
import app.metime.core.feed.SavedAgo
import app.metime.core.feed.savedAgo
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt

/** Test-only signal on a card: its picture is on screen (not the placeholder). Screen readers ignore it. */
val PictureShownKey = SemanticsPropertyKey<Boolean>("PictureShown")
private var SemanticsPropertyReceiver.pictureShown by PictureShownKey

/**
 * One item, artwork first (FR-005–FR-010): a 16:9 picture with the length badge, progress bar and
 * finished or unavailable marks, then the source icon beside the title and a details row. Tinted
 * with colours from its picture, worked out once (CardColors). One screen-reader entry (FR-017).
 * Only unavailable items react to a tap (FR-013, FR-014).
 */
@Composable
fun LibraryCard(
    item: FeedItem,
    pictures: ImageLoader,
    colors: CardColors,
    now: Long,
    onUnavailable: (FeedItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val res = LocalResources.current
    val colours = rememberCardColours(item, colors)
    val palette = animatedTint(colours.palettes, LocalDarkTheme.current)
    var shown by remember(item.id, item.pictureAddress) { mutableStateOf(false) }
    // Saved time from the ticking clock, so it stays true without re-reading (FR-005).
    val saved = savedAgo(item.savedAt, now)
    val label = remember(item, res, saved) { CardText.label(res, item, saved) }
    val tappable =
        if (item.availability is FeedAvailability.Unavailable) {
            Modifier.clickable(onClickLabel = res.getString(R.string.unavailable_action), role = Role.Button) {
                onUnavailable(item)
            }
        } else {
            Modifier
        }
    Column(
        modifier
            .clip(RoundedCornerShape(Tokens.Radius.m))
            .background(palette.container)
            .then(tappable)
            .clearAndSetSemantics {
                contentDescription = label
                testTag = "feed_item_${item.id}"
                pictureShown = shown
            },
    ) {
        CardPicture(item, palette, pictures, colors, colours, onShown = { shown = it })
        CardDetails(item, saved, palette)
    }
}

/** A card's colours: the kind's until the picture's are known, worked out once (research.md R6). */
@Stable
private class CardColours(
    initial: ContentPalettes,
    needed: Boolean,
) {
    var palettes by mutableStateOf(initial)
    var needed by mutableStateOf(needed)
}

@Composable
private fun rememberCardColours(
    item: FeedItem,
    colors: CardColors,
): CardColours {
    val address = item.pictureAddress
    val colours =
        remember(item.id, address) {
            val remembered = address?.let(colors::remembered)
            CardColours(remembered ?: colors.forKind(item.kind), needed = address != null && remembered == null)
        }
    LaunchedEffect(address) {
        if (address != null && colours.needed) {
            withContext(Dispatchers.IO) { colors.known(address) }?.let {
                colours.palettes = it
                colours.needed = false
            }
        }
    }
    return colours
}

@Composable
private fun CardPicture(
    item: FeedItem,
    palette: CardTint,
    pictures: ImageLoader,
    colors: CardColors,
    colours: CardColours,
    onShown: (Boolean) -> Unit,
) {
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(PICTURE_RATIO)
            .background(palette.placeholder),
    ) {
        // The kind's glyph stays underneath, so a missing or slow picture never leaves a hole.
        Icon(
            painterResource(CardText.kindIcon(item.kind)),
            contentDescription = null,
            tint = palette.onPlaceholder,
            modifier = Modifier.align(Alignment.Center).size(PLACEHOLDER_ICON),
        )
        item.pictureAddress?.let { address -> Picture(item, address, pictures, colors, colours, onShown) }
        PictureMarks(item, palette)
    }
}

/** The picture itself; on first load it hands a small copy to CardColors. */
@Composable
private fun Picture(
    item: FeedItem,
    address: String,
    pictures: ImageLoader,
    colors: CardColors,
    colours: CardColours,
    onShown: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Keyed on the address only: switching to hardware pixels once the colours are known would
    // cancel and repeat the download.
    val softwarePixels = remember(address) { colours.needed }
    val request =
        remember(address) {
            ImageRequest
                .Builder(context)
                .data(address)
                // Software pixels only while the colours still have to be worked out.
                .allowHardware(!softwarePixels)
                .build()
        }
    AsyncImage(
        model = request,
        imageLoader = pictures,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        colorFilter = if (item.availability is FeedAvailability.Unavailable) Grayscale else null,
        modifier = Modifier.fillMaxSize(),
        onSuccess = { state ->
            onShown(true)
            if (colours.needed && softwarePixels) {
                val bitmap = state.result.image.toBitmap()
                scope.launch {
                    val (pixels, w, h) = withContext(Dispatchers.Default) { downsample(bitmap) }
                    if (colours.needed) {
                        colours.palettes = colors.learn(address, pixels, w, h)
                        colours.needed = false
                    }
                }
            }
        },
        onError = { onShown(false) },
    )
}

/** Length badge, finished mark, progress bar and unavailable label, over the picture. */
@Composable
private fun BoxScope.PictureMarks(
    item: FeedItem,
    palette: CardTint,
) {
    val res = LocalResources.current
    item.length?.let { length ->
        Badge(CardText.badge(res, length), Modifier.align(Alignment.BottomEnd).padding(Tokens.Spacing.xs))
    }
    if (item.progress == Progress.Finished) {
        Icon(
            Icons.Filled.CheckCircle,
            contentDescription = null,
            tint = Color.White,
            modifier =
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(Tokens.Spacing.xs)
                    .background(Scrim, CircleShape)
                    .padding(Tokens.Spacing.xxs / 2)
                    .size(FINISHED_ICON),
        )
    }
    (item.progress as? Progress.Partial)?.fraction?.let { fraction ->
        ProgressBar(fraction.toFloat(), palette.primary, Modifier.align(Alignment.BottomStart))
    }
    if (item.availability is FeedAvailability.Unavailable) {
        Badge(res.getString(R.string.unavailable), Modifier.align(Alignment.TopStart).padding(Tokens.Spacing.xs))
    }
}

/** Source icon beside the title, then "Kind · Saved …", and the notes mark. */
@Composable
private fun CardDetails(
    item: FeedItem,
    saved: SavedAgo,
    palette: CardTint,
) {
    val res = LocalResources.current
    val onCard = palette.onContainer
    Row(
        Modifier.padding(Tokens.Spacing.s),
        horizontalArrangement = Arrangement.spacedBy(Tokens.Spacing.s),
    ) {
        Icon(
            painterResource(CardText.sourceIcon(item.source.icon)),
            contentDescription = null,
            tint = onCard,
            modifier = Modifier.padding(top = Tokens.Spacing.xxs / 2).size(SOURCE_ICON),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Tokens.Spacing.xxs)) {
            Text(
                item.title,
                style = MaterialTheme.typography.titleMedium,
                color = onCard,
                // Three lines, then an ellipsis; at large text sizes the whole title (as on iOS).
                maxLines = if (LocalDensity.current.fontScale >= LARGE_TEXT) Int.MAX_VALUE else TITLE_LINES,
                overflow = TextOverflow.Ellipsis,
            )
            val details =
                res.getString(
                    R.string.card_details,
                    CardText.kind(res, item.kind),
                    CardText.saved(res, saved),
                )
            Text(details, style = MaterialTheme.typography.bodySmall, color = onCard)
        }
        if (item.hasNotes) {
            Icon(
                Icons.AutoMirrored.Outlined.StickyNote2,
                contentDescription = null,
                tint = onCard,
                modifier = Modifier.size(NOTE_ICON),
            )
        }
    }
}

/** Light text on a dark scrim: readable over any picture (white on 70 % black is at least 8:1). */
@Composable
private fun Badge(
    text: String,
    modifier: Modifier = Modifier,
) = Text(
    text,
    style = MaterialTheme.typography.labelMedium,
    color = Color.White,
    modifier =
        modifier
            .background(Scrim, RoundedCornerShape(Tokens.Radius.s))
            .padding(horizontal = Tokens.Spacing.xs, vertical = Tokens.Spacing.xxs / 2),
)

/** A thin bar along the picture's bottom edge; the track keeps it visible on light pictures. */
@Composable
private fun ProgressBar(
    fraction: Float,
    colour: Color,
    modifier: Modifier = Modifier,
) = Box(modifier.fillMaxWidth().height(PROGRESS_HEIGHT).background(Scrim)) {
    Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(PROGRESS_HEIGHT).background(colour))
}

/** The colours a card is drawn with. */
private class CardTint(
    val container: Color,
    val onContainer: Color,
    val primary: Color,
    /** Behind the kind's glyph when there's no picture: vivid in light and dark, like artwork. */
    val placeholder: Color,
    val onPlaceholder: Color,
)

/**
 * The card's colours, fading from the kind's to the picture's when those arrive (FR-015); they
 * switch at once when reduced motion is on.
 */
@Composable
private fun animatedTint(
    palettes: ContentPalettes,
    dark: Boolean,
): CardTint {
    val palette = if (dark) palettes.dark else palettes.light
    val spec = if (LocalReduceMotion.current) snap<Color>() else tween(Tokens.Motion.MEDIUM_MS)
    val container by animateColorAsState(Color(palette.container), spec, label = "container")
    val onContainer by animateColorAsState(Color(palette.onContainer), spec, label = "onContainer")
    val primary by animateColorAsState(Color(palette.primary), spec, label = "primary")
    // The light palette's primary pair is vivid and meets AA; the dark one's is pale.
    val placeholder by animateColorAsState(Color(palettes.light.primary), spec, label = "placeholder")
    val onPlaceholder by animateColorAsState(Color(palettes.light.onPrimary), spec, label = "onPlaceholder")
    return CardTint(container, onContainer, primary, placeholder, onPlaceholder)
}

/** At most 128 px a side, ARGB row by row, for CardColors.learn. */
private fun downsample(bitmap: Bitmap): Triple<IntArray, Int, Int> {
    val scale = minOf(1f, MAX_COLOUR_SIDE.toFloat() / max(bitmap.width, bitmap.height))
    val w = max(1, (bitmap.width * scale).roundToInt())
    val h = max(1, (bitmap.height * scale).roundToInt())
    val small = Bitmap.createScaledBitmap(bitmap, w, h, true)
    val pixels = IntArray(w * h)
    small.getPixels(pixels, 0, w, 0, 0, w, h)
    if (small !== bitmap) small.recycle()
    return Triple(pixels, w, h)
}

/** Black at 70 %. */
private val Scrim = Color.Black.copy(alpha = 0.7f)
private val Grayscale = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })
private const val PICTURE_RATIO = 16f / 9f
private const val TITLE_LINES = 3

/** Font scale from which titles aren't cut short (the largest system sizes). */
private const val LARGE_TEXT = 1.5f
private const val MAX_COLOUR_SIDE = 128
private val SOURCE_ICON = 20.dp
private val NOTE_ICON = 18.dp
private val FINISHED_ICON = 20.dp
private val PLACEHOLDER_ICON = 48.dp
private val PROGRESS_HEIGHT = 4.dp
