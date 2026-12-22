package app.metime.core.feed

import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.ItemState
import app.metime.core.music.AlbumSummary
import app.metime.core.shows.ShowSummary

/**
 * Display-ready library items for the Library feed (data-model.md, Display model). Nothing here is
 * stored; it's worked out from library rows when a page is read. Timestamps are UTC epoch
 * milliseconds, like the rest of the core.
 */
data class FeedItem(
    val id: String,
    /** The stored title, never empty. Items from the user's folders show only this (FR-019). */
    val title: String,
    val kind: ItemKind,
    val source: SourceInfo,
    /** An address the image loader may fetch, or null for the kind's placeholder. */
    val pictureAddress: String?,
    val length: ItemLength?,
    val progress: Progress,
    val savedAt: Long,
    val savedAgo: SavedAgo,
    val hasNotes: Boolean,
    val availability: FeedAvailability,
    /** This item's position, to page after it or reload down to it. */
    val cursor: FeedCursor,
    /**
     * The picture kept with the item (feature 003, FR-015b), a file path, or null. The image loader
     * reads it first; if the file is missing (after an Android cloud restore) it uses
     * [pictureAddress] and hands the bytes back to be kept again.
     */
    val keptPicturePath: String? = null,
    /**
     * Changes when the kept picture is replaced at the same path (an album's cover found online,
     * feature 007 R14), so the card loads it again. Null for pictures that are never replaced.
     */
    val pictureVersion: String? = null,
    /** The stored state, so the card menu offers Mark as finished or Mark as not finished (feature 004 FR-040). */
    val state: ItemState = ItemState.Unplayed,
    /**
     * Who posted it, for an item whose only title is its address (a Facebook reel with no caption):
     * the card shows "Reel by <name>" instead of the address. Null when there's a real title.
     */
    val byline: Byline? = null,
    /** For a podcast or blog followed through its feed (feature 005, research R12); null otherwise. */
    val show: ShowSummary? = null,
    /** A web link whose page announces a feed: the card offers "Follow as a blog" (feature 005 scenario 5.3). */
    val followableFeed: String? = null,
    /** An album from the user's music folders (feature 007, FR-020); null otherwise. */
    val album: AlbumSummary? = null,
) {
    /**
     * The card's identity in the list: the item and its section. An item whose length becomes known
     * moves up to another section as a new card, so the list keeps its place instead of following
     * it there (FR-004).
     */
    val listKey: String
        get() = if (cursor.unknownLength) "$id/unknown-length" else id

    /**
     * Whether the card gets a play button: a video, an episode or a media file that's available
     * (feature 002/004; one rule for both apps, CLEANUP). A show opens its screen instead.
     */
    val playable: Boolean
        get() =
            availability is FeedAvailability.Available &&
                (kind == ItemKind.Video || kind == ItemKind.PodcastEpisode || kind == ItemKind.LocalMedia)
}

/** "<kind> by <name>" for a card with no real title; the apps word it in the user's language. */
data class Byline(
    val name: String,
    val kind: BylineKind,
)

enum class BylineKind { REEL, VIDEO, POST }

/**
 * A position in the feed: (savedAt, id), and which section it's in when the Library is filtered by
 * length (FR-020): items of unknown length follow all the others. Still valid after the item there
 * is removed.
 */
data class FeedCursor(
    val savedAt: Long,
    val id: String,
    val unknownLength: Boolean = false,
) {
    /** Whether this position is further down the list than [other]. */
    fun isBelow(other: FeedCursor): Boolean =
        when {
            unknownLength != other.unknownLength -> unknownLength
            savedAt != other.savedAt -> savedAt < other.savedAt
            else -> id < other.id
        }
}

/**
 * A page of items, in the feed's order. [next] continues down the list and [previous] up it;
 * each is null when that end of the library was reached.
 */
data class FeedPage(
    val items: List<FeedItem>,
    val next: FeedCursor?,
    val previous: FeedCursor? = null,
)

sealed interface ItemLength {
    /** Media length. */
    data class Duration(
        val seconds: Long,
    ) : ItemLength

    /** Estimated reading time for an article ("6 min read"). */
    data class ReadingTime(
        val minutes: Int,
    ) : ItemLength

    /**
     * Not known, and said so on the card: only while the Library is filtered by length (FR-020).
     * Otherwise an unknown length is null and the card shows nothing.
     */
    data object Unknown : ItemLength
}

sealed interface Progress {
    /** Not started: nothing is shown. */
    data object None : Progress

    /** Started. [fraction] is 0–1, or null when the length isn't known. */
    data class Partial(
        val fraction: Double?,
    ) : Progress

    data object Finished : Progress
}

/** When an item was saved, relative for a week, then a date. Each app formats it in its locale. */
sealed interface SavedAgo {
    data object JustNow : SavedAgo

    data class Minutes(
        val count: Int,
    ) : SavedAgo

    data class Hours(
        val count: Int,
    ) : SavedAgo

    data class Days(
        val count: Int,
    ) : SavedAgo

    data class Date(
        val epochMillis: Long,
    ) : SavedAgo
}

sealed interface FeedAvailability {
    data object Available : FeedAvailability

    data class Unavailable(
        val reason: UnavailableReason,
    ) : FeedAvailability
}

enum class UnavailableReason {
    /** A file from the user's folder that's no longer there. */
    FILE_MISSING,

    /** Removed from where it was saved (the video, episode or page is gone). */
    REMOVED_AT_SOURCE,
}

/** Where an item came from, as an icon (research.md R7). Names are localised in each app, by [icon]. */
data class SourceInfo(
    /** The stored source value. */
    val key: String,
    val icon: SourceIcon,
    /** False when [icon] is the generic one for the item's kind. */
    val isKnown: Boolean,
)

/**
 * The icon beside a card's title. [isBrandLogo] icons are the brand's own logo (design/brands), shown in
 * its own colours and never tinted; the rest are MeTime's glyphs, tinted to match the card.
 */
enum class SourceIcon(
    val isBrandLogo: Boolean = false,
) {
    YOUTUBE(isBrandLogo = true),
    TIKTOK(isBrandLogo = true),
    INSTAGRAM(isBrandLogo = true),
    FACEBOOK(isBrandLogo = true),
    X(isBrandLogo = true),
    THREADS(isBrandLogo = true),
    SPOTIFY(isBrandLogo = true),
    PODCAST,
    RSS(isBrandLogo = true),
    WEB,
    YOUR_FILES,
    GENERIC_VIDEO,
    GENERIC_PODCAST,
    GENERIC_LINK,
    GENERIC_FILE,
    GENERIC,
}

/**
 * Picture addresses a debug build or a test may use as they are: bundled sample pictures or a
 * local test server (research.md R12). Release builds never supply one.
 */
fun interface TestPictureAddresses {
    fun allows(address: String): Boolean
}
