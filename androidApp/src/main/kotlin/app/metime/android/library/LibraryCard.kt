package app.metime.android.library

import android.graphics.Bitmap
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.metime.android.R
import app.metime.android.shows.ShowText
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
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/** Test-only signal on a card: its picture is on screen (not the placeholder). Screen readers ignore it. */
val PictureShownKey = SemanticsPropertyKey<Boolean>("PictureShown")
private var SemanticsPropertyReceiver.pictureShown by PictureShownKey

/**
 * One item, artwork first (FR-005–FR-010): a 16:9 picture with the length badge, progress bar and
 * finished or unavailable marks, then the source icon beside the title and a details row. Tinted
 * with colours from its picture, worked out once (CardColors). One screen-reader entry (FR-017).
 * A tap opens the item (feature 004 FR-001); on an unavailable item it explains why (FR-014).
 */
@Composable
fun LibraryCard(
    item: FeedItem,
    pictures: ImageLoader,
    colors: CardColors,
    now: Long,
    onUnavailable: (FeedItem) -> Unit,
    modifier: Modifier = Modifier,
    /** A web picture was shown for an item whose picture isn't kept yet (feature 003, FR-015b). */
    onPictureNotKept: (FeedItem) -> Unit = {},
    /** Feature 003 US6: long press (or the screen reader's action) offers Delete (FR-028). */
    onDelete: ((FeedItem) -> Unit)? = null,
    /** Feature 004: a tap (or the screen reader's "Open") opens the item (FR-001). */
    onOpen: ((FeedItem) -> Unit)? = null,
    /** Feature 004: Mark as finished (true) or not finished (false) from the menu (FR-040). */
    onMarkFinished: ((FeedItem, Boolean) -> Unit)? = null,
    /** Feature 005: a show's and a followable page's menu items. */
    shows: ShowCardActions? = null,
    /** Feature 006: "Add to playlist" from the menu (FR-010). */
    onAddToPlaylist: ((FeedItem) -> Unit)? = null,
) {
    val res = LocalResources.current
    val picture = rememberCardPicture(item)
    val colours = rememberCardColours(item, picture?.key, colors)
    val palette = animatedTint(colours.palettes, LocalDarkTheme.current)
    var shown by remember(item.id, picture?.key) { mutableStateOf(false) }
    // Saved time from the ticking clock, so it stays true without re-reading (FR-005).
    val saved = savedAgo(item.savedAt, now)
    val label = remember(item, res, saved) { CardText.label(res, item, saved) }
    val unavailable = item.availability is FeedAvailability.Unavailable
    var menuOpen by remember(item.id) { mutableStateOf(false) }
    val interaction =
        cardInteraction(
            item,
            res,
            onUnavailable.takeIf { unavailable },
            onOpen,
            onMarkFinished,
            onDelete,
            onLongPress = { menuOpen = true },
            shows = shows,
            onAddToPlaylist = onAddToPlaylist,
        )
    Column(modifier) {
        // A show reads as a collection at a glance (research R12).
        if (item.show != null) ShowStack(palette.primary)
        Box {
            Column(
                Modifier
                    .clip(RoundedCornerShape(Tokens.Radius.m))
                    .background(palette.container)
                    // A hairline edge on top, so a white picture doesn't run into the feed's background.
                    .border(
                        0.5.dp,
                        MaterialTheme.colorScheme.onBackground.copy(alpha = CARD_EDGE_ALPHA),
                        RoundedCornerShape(Tokens.Radius.m),
                    ).then(interaction.taps)
                    .clearAndSetSemantics {
                        contentDescription = label
                        testTag = "feed_item_${item.id}"
                        pictureShown = shown
                        cardActions(interaction)
                    },
            ) {
                CardPicture(
                    item,
                    picture,
                    palette,
                    pictures,
                    colors,
                    colours,
                    onShown = { shown = it },
                    onPictureNotKept,
                )
                CardDetails(item, saved, palette)
            }
            if (interaction.menu.isNotEmpty()) CardMenu(menuOpen, interaction.menu, onDismiss = { menuOpen = false })
        }
    }
}

/** Two thin layers above a show's card, as a stack of episodes (research R12). Decorative. */
@Composable
private fun ShowStack(primary: Color) {
    Column(
        Modifier.fillMaxWidth().padding(bottom = 2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .padding(horizontal = Tokens.Spacing.l)
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp))
                .background(primary.copy(alpha = STACK_BACK_ALPHA)),
        )
        Box(
            Modifier
                .padding(horizontal = Tokens.Spacing.s)
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp))
                .background(primary.copy(alpha = STACK_FRONT_ALPHA)),
        )
    }
}

private const val STACK_BACK_ALPHA = 0.45f
private const val STACK_FRONT_ALPHA = 0.7f

private const val PHOTO_BACKDROP_ALPHA = 0.6f
private val PHOTO_BACKDROP_BLUR = 24.dp

private const val CARD_EDGE_ALPHA = 0.12f

/**
 * Where a card's picture comes from (feature 003, FR-015b): the picture kept with the item when its
 * file is there, else the web address. [key] names the picture for its remembered colours.
 */
private class CardPictureSource(
    val data: Any,
    val key: String,
    val kept: Boolean,
)

@Composable
private fun rememberCardPicture(item: FeedItem): CardPictureSource? =
    remember(item.keptPicturePath, item.pictureAddress, item.pictureVersion) {
        // A kept file can be missing after an Android cloud restore: then the web address is used
        // and the picture is kept again.
        val kept = item.keptPicturePath?.let(::File)?.takeIf(File::exists)
        val address = item.pictureAddress
        when {
            // A replaced picture (pictureVersion) gets its own colours.
            kept != null ->
                CardPictureSource(
                    kept,
                    address ?: listOfNotNull(kept.path, item.pictureVersion).joinToString("#"),
                    kept = true,
                )
            address != null -> CardPictureSource(address, address, kept = false)
            else -> null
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
    address: String?,
    colors: CardColors,
): CardColours {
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
    picture: CardPictureSource?,
    palette: CardTint,
    pictures: ImageLoader,
    colors: CardColors,
    colours: CardColours,
    onShown: (Boolean) -> Unit,
    onPictureNotKept: (FeedItem) -> Unit,
) {
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(PICTURE_RATIO)
            .background(palette.placeholder),
    ) {
        val playable = CardText.isPlayable(item)
        // The kind's glyph stays underneath, so a missing or slow picture never leaves a hole. Media
        // shows the play button there instead.
        if (!playable) {
            Icon(
                painterResource(CardText.kindIcon(item.kind)),
                contentDescription = null,
                tint = palette.onPlaceholder,
                modifier = Modifier.align(Alignment.Center).size(PLACEHOLDER_ICON),
            )
        }
        picture?.let { Picture(item, it, pictures, colors, colours, onShown, onPictureNotKept) }
        if (playable) PlayButton(Modifier.align(Alignment.Center))
        PictureMarks(item, palette)
    }
}

/** The picture itself; on first load it hands a small copy to CardColors. */
@Composable
private fun Picture(
    item: FeedItem,
    source: CardPictureSource,
    pictures: ImageLoader,
    colors: CardColors,
    colours: CardColours,
    onShown: (Boolean) -> Unit,
    onPictureNotKept: (FeedItem) -> Unit,
) {
    val address = source.key
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Keyed on the address only: switching to hardware pixels once the colours are known would
    // cancel and repeat the download.
    val softwarePixels = remember(address) { colours.needed }
    val request =
        remember(address) {
            ImageRequest
                .Builder(context)
                .data(source.data)
                // Software pixels only while the colours still have to be worked out.
                .allowHardware(!softwarePixels)
                .build()
        }
    val filter = if (item.availability is FeedAvailability.Unavailable) Grayscale else null
    // A person's photo is shown whole, over a blurred copy of itself: a 16:9 crop may cut the face.
    val whole = item.album?.hasArtistPhoto == true
    if (whole) {
        AsyncImage(
            model = request,
            imageLoader = pictures,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            colorFilter = filter,
            alpha = PHOTO_BACKDROP_ALPHA,
            modifier = Modifier.fillMaxSize().blur(PHOTO_BACKDROP_BLUR),
        )
    }
    AsyncImage(
        model = request,
        imageLoader = pictures,
        contentDescription = null,
        contentScale = if (whole) ContentScale.Fit else ContentScale.Crop,
        colorFilter = filter,
        modifier = Modifier.fillMaxSize(),
        onSuccess = { state ->
            onShown(true)
            if (!source.kept) onPictureNotKept(item)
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
    // A show's sign-in problem, else its new episodes (research R12).
    item.show?.let { show ->
        val text =
            when {
                show.needsSignIn ->
                    res.getString(
                        if (show.hasCredentials) R.string.show_sign_in_failed else R.string.show_badge_sign_in,
                    )
                show.newCount > 0 -> res.getString(R.string.show_new, show.newCount)
                else -> null
            }
        text?.let { Badge(it, Modifier.align(Alignment.TopEnd).padding(Tokens.Spacing.xs)) }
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
        val icon = item.source.icon
        // Brand logos fill the whole box in their own colours; MeTime's glyphs sit inside it, tinted.
        Icon(
            painterResource(CardText.cardIcon(item)),
            contentDescription = null,
            tint = if (icon.isBrandLogo) Color.Unspecified else onCard,
            modifier =
                Modifier
                    .size(SOURCE_ICON)
                    .padding(if (icon.isBrandLogo) 0.dp else (SOURCE_ICON - SOURCE_GLYPH) / 2),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Tokens.Spacing.xxs)) {
            Text(
                CardText.title(res, item),
                style = MaterialTheme.typography.titleMedium,
                color = onCard,
                // Three lines, then an ellipsis; at large text sizes the whole title (as on iOS).
                maxLines = if (LocalDensity.current.fontScale >= LARGE_TEXT) Int.MAX_VALUE else TITLE_LINES,
                overflow = TextOverflow.Ellipsis,
            )
            val details =
                item.album?.let { CardText.albumDetails(res, it) } ?: item.show?.let { show ->
                    // "Podcast · 12 episodes".
                    res.getString(R.string.card_details, ShowText.kind(res, show), ShowText.count(res, show))
                } ?: res.getString(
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
internal val Scrim = Color.Black.copy(alpha = 0.7f)
private val Grayscale = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })
private const val PICTURE_RATIO = 16f / 9f
private const val TITLE_LINES = 3

/** Font scale from which titles aren't cut short (the largest system sizes). */
private const val LARGE_TEXT = 1.3f
private const val MAX_COLOUR_SIDE = 128
private val SOURCE_ICON = 24.dp

/** MeTime's own glyphs, inside the icon box. */
private val SOURCE_GLYPH = 20.dp
private val NOTE_ICON = 18.dp
private val FINISHED_ICON = 20.dp
private val PLACEHOLDER_ICON = 48.dp
