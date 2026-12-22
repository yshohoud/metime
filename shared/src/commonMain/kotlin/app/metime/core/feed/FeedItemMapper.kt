package app.metime.core.feed

import app.metime.core.capture.LinkNormalizer
import app.metime.core.capture.ShareParser
import app.metime.core.library.model.Availability
import app.metime.core.library.model.ContentItem
import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.ItemState
import app.metime.core.lookup.Metadata
import app.metime.core.music.AlbumSummary
import app.metime.core.shows.ShowSummary
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import okio.Path
import kotlin.math.roundToLong

/**
 * Library row → [FeedItem] (data-model.md FeedItem.pictureAddress, FeedItem.length,
 * FeedItem.progress, FeedItem.savedAgo, FeedItem.hasNotes, FeedItem.availability, FeedItem.kind,
 * FeedItem.cursor). Damaged or unexpected values never throw; they show less (spec edge cases).
 *
 * [testPictures], supplied only by debug builds and tests, keeps the addresses it allows as they
 * are (bundled sample pictures, a local test server; research.md R12). The core itself knows no
 * test address, so release builds contain none (invariant 15).
 */
internal class FeedItemMapper(
    private val testPictures: TestPictureAddresses?,
    private val picturesDir: Path? = null,
) {
    /** [inUnknownLengths]: the item is listed among those of unknown length (FR-020), and its card says so. */
    fun map(
        item: ContentItem,
        hasNotes: Boolean,
        now: Long,
        show: ShowSummary? = null,
        inUnknownLengths: Boolean = false,
        album: AlbumSummary? = null,
    ): FeedItem {
        val length = length(item) ?: ItemLength.Unknown.takeIf { inUnknownLengths }
        return FeedItem(
            id = item.id,
            title = item.title,
            kind = item.kind,
            source = SourceCatalog.lookup(item.source, item.kind),
            pictureAddress = item.thumbnailUrl?.let(::pictureAddress),
            length = length,
            progress = progress(item, length),
            savedAt = item.savedAt,
            savedAgo = savedAgo(item.savedAt, now),
            hasNotes = hasNotes,
            availability = availability(item),
            cursor = FeedCursor(item.savedAt, item.id, inUnknownLengths),
            keptPicturePath =
                picturesDir
                    ?.takeIf {
                        Metadata.isPictureKept(
                            item.metadata,
                        )
                    }?.let { (it / "${item.id}.jpg").toString() },
            pictureVersion = Metadata.coverVersion(item.metadata).takeIf { item.kind == ItemKind.Album },
            state = item.state,
            byline = byline(item),
            show = show.takeIf { item.kind == ItemKind.Show },
            album = album.takeIf { item.kind == ItemKind.Album },
            // A saved page (scenario 5.3), not a video or an episode whose page happens to have a feed.
            followableFeed =
                Metadata.followableFeed(item.metadata).takeIf {
                    item.kind == ItemKind.Link ||
                        item.kind == ItemKind.Article
                },
        )
    }

    /** The poster's name, only while the title is still the item's address (nothing better was found). */
    private fun byline(item: ContentItem): Byline? {
        val url = item.url ?: return null
        if (item.title != ShareParser.readable(url)) return null
        val name = Metadata.author(item.metadata) ?: return null
        val kind =
            when {
                item.kind == ItemKind.Video && REEL in url -> BylineKind.REEL
                item.kind == ItemKind.Video -> BylineKind.VIDEO
                else -> BylineKind.POST
            }
        return Byline(name, kind)
    }

    /** The length a card shows, or null when it isn't known. */
    fun length(item: ContentItem): ItemLength? =
        when (item.kind) {
            ItemKind.Article -> readingMinutes(item.metadata)?.let { ItemLength.ReadingTime(it) }
            ItemKind.Link -> null
            else -> usableDuration(item.durationSeconds)?.let { ItemLength.Duration(it) }
        }

    private fun usableDuration(seconds: Long?): Long? = seconds?.takeIf { it in 1..MAX_SECONDS }

    private fun readingMinutes(metadata: String): Int? {
        val words = wordCount(metadata)?.takeIf { it > 0 } ?: return null
        val minutes = maxOf(1L, (words.toDouble() / WORDS_PER_MINUTE).roundToLong())
        return minutes.takeIf { it <= MAX_SECONDS / SECONDS_PER_MINUTE }?.toInt()
    }

    private fun wordCount(metadata: String): Long? {
        val json =
            try {
                Json.parseToJsonElement(metadata)
            } catch (_: SerializationException) {
                return null
            }
        val value = (json as? JsonObject)?.get("word_count") as? JsonPrimitive ?: return null
        return if (value.isString) null else value.longOrNull
    }

    private fun progress(
        item: ContentItem,
        length: ItemLength?,
    ): Progress =
        when (item.state) {
            ItemState.Finished -> Progress.Finished
            ItemState.InProgress -> {
                val total = (length as? ItemLength.Duration)?.seconds
                Progress.Partial(total?.let { (item.progressSeconds.toDouble() / it).coerceIn(0.0, 1.0) })
            }
            ItemState.Unplayed, is ItemState.Unknown -> Progress.None
        }

    private fun availability(item: ContentItem): FeedAvailability =
        when (item.availability) {
            Availability.Unavailable -> {
                val local = item.kind == ItemKind.LocalMedia
                FeedAvailability.Unavailable(
                    if (local) UnavailableReason.FILE_MISSING else UnavailableReason.REMOVED_AT_SOURCE,
                )
            }
            // A value from a newer version isn't evidence the item is gone.
            Availability.Available, is Availability.Unknown -> FeedAvailability.Available
        }

    /** Only https pictures are loaded; http is upgraded, since both platforms block it (research.md R5). */
    internal fun pictureAddress(raw: String): String? {
        val address = raw.trim()
        if (testPictures?.allows(address) == true) return address
        val match = webPattern.matchEntire(address) ?: return null
        val (_, authority, rest) = match.destructured
        // A bracketed IPv6 literal keeps its colons: "[fe80::1]:8443" is host "[fe80::1]".
        val host =
            if (authority.startsWith("[")) authority.substringBefore(']') + "]" else authority.substringBefore(':')
        // A user name or password in the address would identify the user to the host (FR-018).
        // A private, loopback, link-local or `.local` host would reach the user's own network (CLEANUP).
        val usable = host.isNotEmpty() && '@' !in authority && LinkNormalizer.isPublicHost(host.lowercase())
        return when {
            !usable -> null
            // An explicit http port would point https at the wrong port.
            else -> "https://${authority.removeSuffix(":80")}$rest"
        }
    }

    private companion object {
        const val WORDS_PER_MINUTE = 225.0
        const val SECONDS_PER_MINUTE = 60L
        const val MAX_SECONDS = 100L * 60 * 60

        /** Facebook's and Instagram's reel addresses: /reel/<id> and /reels/<id>. */
        const val REEL = "/reel"
        val webPattern = Regex("^(https?)://([^/?#\\s]+)([^\\s]*)$", RegexOption.IGNORE_CASE)
    }
}

/**
 * When something saved at [savedAt] was saved, seen at [now]: relative for a week, then a date;
 * a time in the future counts as just now (data-model.md FeedItem.savedAgo). Pages carry it as of
 * their read; the apps call this with a ticking clock to keep labels current without re-reading.
 */
fun savedAgo(
    savedAt: Long,
    now: Long,
): SavedAgo {
    val ago = now - savedAt
    return when {
        ago < MINUTE -> SavedAgo.JustNow
        ago < HOUR -> SavedAgo.Minutes((ago / MINUTE).toInt())
        ago < DAY -> SavedAgo.Hours((ago / HOUR).toInt())
        ago < WEEK -> SavedAgo.Days((ago / DAY).toInt())
        else -> SavedAgo.Date(savedAt)
    }
}

private const val MINUTE = 60_000L
private const val HOUR = 60 * MINUTE
private const val DAY = 24 * HOUR
private const val WEEK = 7 * DAY
