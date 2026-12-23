package app.metime.android.library

import android.content.res.Resources
import androidx.annotation.DrawableRes
import app.metime.android.R
import app.metime.android.music.MusicText
import app.metime.android.shows.ShowText
import app.metime.core.feed.BylineKind
import app.metime.core.feed.FeedAvailability
import app.metime.core.feed.FeedItem
import app.metime.core.feed.ItemLength
import app.metime.core.feed.Progress
import app.metime.core.feed.SavedAgo
import app.metime.core.feed.SourceIcon
import app.metime.core.feed.UnavailableReason
import app.metime.core.library.model.ItemKind
import app.metime.core.music.AlbumSummary
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** What a card says, in the user's language (research.md R8). The core decides; this only words it. */
@Suppress("TooManyFunctions") // Every text and glyph on a card, in one owner.
internal object CardText {
    fun kind(
        res: Resources,
        kind: ItemKind,
    ): String =
        res.getString(
            when (kind) {
                ItemKind.Video -> R.string.kind_video
                ItemKind.PodcastEpisode -> R.string.kind_podcast
                ItemKind.Article -> R.string.kind_article
                ItemKind.Link -> R.string.kind_link
                ItemKind.LocalMedia -> R.string.kind_local
                ItemKind.Album -> R.string.kind_album
                ItemKind.Show -> R.string.kind_show
                // Only YouTube links are recognised as playlists today.
                ItemKind.Playlist -> R.string.kind_youtube_playlist
                is ItemKind.Unknown -> R.string.kind_unknown
            },
        )

    fun source(
        res: Resources,
        icon: SourceIcon,
    ): String = res.getString(sourceNames.getValue(icon))

    @DrawableRes
    fun sourceIcon(icon: SourceIcon): Int = sourceIcons.getValue(icon)

    /** The glyph beside a card's title: an album's says music or other audio (FR-020a), else the source's. */
    @DrawableRes
    fun cardIcon(item: FeedItem): Int =
        when (item.album?.isMusic) {
            null -> sourceIcon(item.source.icon)
            true -> R.drawable.icon_source_music
            false -> R.drawable.icon_source_audio
        }

    private val sourceNames =
        mapOf(
            SourceIcon.YOUTUBE to R.string.source_youtube,
            SourceIcon.TIKTOK to R.string.source_tiktok,
            SourceIcon.INSTAGRAM to R.string.source_instagram,
            SourceIcon.FACEBOOK to R.string.source_facebook,
            SourceIcon.X to R.string.source_x,
            SourceIcon.THREADS to R.string.source_threads,
            SourceIcon.SPOTIFY to R.string.source_spotify,
            SourceIcon.PODCAST to R.string.source_podcast,
            SourceIcon.RSS to R.string.source_rss,
            SourceIcon.WEB to R.string.source_web,
            SourceIcon.YOUR_FILES to R.string.source_your_files,
            SourceIcon.GENERIC_VIDEO to R.string.source_generic_video,
            SourceIcon.GENERIC_PODCAST to R.string.source_generic_podcast,
            SourceIcon.GENERIC_LINK to R.string.source_generic_link,
            SourceIcon.GENERIC_FILE to R.string.source_generic_file,
            SourceIcon.GENERIC to R.string.source_generic,
        )

    private val sourceIcons =
        mapOf(
            SourceIcon.YOUTUBE to R.drawable.icon_source_youtube,
            SourceIcon.TIKTOK to R.drawable.icon_source_tiktok,
            SourceIcon.INSTAGRAM to R.drawable.icon_source_instagram,
            SourceIcon.FACEBOOK to R.drawable.icon_source_facebook,
            SourceIcon.X to R.drawable.icon_source_x,
            SourceIcon.THREADS to R.drawable.icon_source_threads,
            SourceIcon.SPOTIFY to R.drawable.icon_source_spotify,
            SourceIcon.PODCAST to R.drawable.icon_source_podcast,
            SourceIcon.RSS to R.drawable.icon_source_rss,
            SourceIcon.WEB to R.drawable.icon_source_web,
            SourceIcon.YOUR_FILES to R.drawable.icon_source_your_files,
            SourceIcon.GENERIC_VIDEO to R.drawable.icon_source_generic_video,
            SourceIcon.GENERIC_PODCAST to R.drawable.icon_source_generic_podcast,
            SourceIcon.GENERIC_LINK to R.drawable.icon_source_generic_link,
            SourceIcon.GENERIC_FILE to R.drawable.icon_source_generic_file,
            SourceIcon.GENERIC to R.drawable.icon_source_generic,
        )

    /** Videos, episodes and media files get a play button; not when they're unavailable (the core's rule). */
    fun isPlayable(item: FeedItem): Boolean = item.playable

    /** The placeholder glyph for a card with no picture. */
    @DrawableRes
    fun kindIcon(kind: ItemKind): Int =
        when (kind) {
            ItemKind.Video, ItemKind.Playlist -> R.drawable.icon_source_generic_video
            ItemKind.PodcastEpisode, ItemKind.Show -> R.drawable.icon_source_generic_podcast
            ItemKind.Article, ItemKind.Link -> R.drawable.icon_source_generic_link
            ItemKind.LocalMedia, ItemKind.Album -> R.drawable.icon_source_generic_file
            is ItemKind.Unknown -> R.drawable.icon_source_generic
        }

    fun saved(
        res: Resources,
        ago: SavedAgo,
        locale: Locale = Locale.getDefault(),
    ): String =
        when (ago) {
            SavedAgo.JustNow -> res.getString(R.string.saved_just_now)
            is SavedAgo.Minutes -> res.getQuantityString(R.plurals.saved_minutes, ago.count, ago.count)
            is SavedAgo.Hours -> res.getQuantityString(R.plurals.saved_hours, ago.count, ago.count)
            is SavedAgo.Days -> res.getQuantityString(R.plurals.saved_days, ago.count, ago.count)
            is SavedAgo.Date -> {
                val pattern =
                    android.text.format.DateFormat
                        .getBestDateTimePattern(locale, "dMMM")
                val date = java.text.SimpleDateFormat(pattern, locale).format(Date(ago.epochMillis))
                res.getString(R.string.saved_on, date)
            }
        }

    /** The badge on the picture: "12:34", "1:02:03", "6 min read" or "Length unknown". */
    fun badge(
        res: Resources,
        length: ItemLength,
    ): String =
        when (length) {
            ItemLength.Unknown -> res.getString(R.string.length_unknown)
            is ItemLength.ReadingTime -> res.getString(R.string.reading_time, length.minutes)
            is ItemLength.Duration -> {
                val h = length.seconds / SECONDS_PER_HOUR
                val m = (length.seconds % SECONDS_PER_HOUR) / SECONDS_PER_MINUTE
                val s = length.seconds % SECONDS_PER_MINUTE
                if (h > 0) {
                    String.format(Locale.getDefault(), "%d:%02d:%02d", h, m, s)
                } else {
                    String.format(Locale.getDefault(), "%d:%02d", m, s)
                }
            }
        }

    /** The length as a screen reader says it: "12 minutes", "1 hour 5 minutes", "6 minute read". */
    fun spokenLength(
        res: Resources,
        length: ItemLength,
    ): String =
        when (length) {
            ItemLength.Unknown -> res.getString(R.string.length_unknown)
            is ItemLength.ReadingTime ->
                res.getQuantityString(
                    R.plurals.reading_time_spoken,
                    length.minutes,
                    length.minutes,
                )
            is ItemLength.Duration -> {
                val h = (length.seconds / SECONDS_PER_HOUR).toInt()
                val m = ((length.seconds % SECONDS_PER_HOUR) / SECONDS_PER_MINUTE).toInt()
                when {
                    h > 0 && m > 0 ->
                        res.getQuantityString(R.plurals.length_hours_spoken, h, h) + " " +
                            res.getQuantityString(R.plurals.length_minutes_spoken, m, m)
                    h > 0 -> res.getQuantityString(R.plurals.length_hours_spoken, h, h)
                    m > 0 -> res.getQuantityString(R.plurals.length_minutes_spoken, m, m)
                    else -> {
                        val s = length.seconds.toInt()
                        res.getQuantityString(R.plurals.length_seconds_spoken, s, s)
                    }
                }
            }
        }

    /** Null for unplayed items: nothing is shown or said. */
    fun progress(
        res: Resources,
        kind: ItemKind,
        progress: Progress,
    ): String? =
        when (progress) {
            Progress.None -> null
            Progress.Finished -> res.getString(R.string.progress_finished)
            is Progress.Partial -> {
                val fraction = progress.fraction ?: return res.getString(R.string.progress_started)
                val percent = (fraction * PERCENT).roundToInt()
                val format =
                    when (kind) {
                        ItemKind.Video -> R.string.progress_watched
                        ItemKind.Article, ItemKind.Link -> R.string.progress_read
                        else -> R.string.progress_played
                    }
                res.getString(format, percent)
            }
        }

    fun unavailableReason(
        res: Resources,
        reason: UnavailableReason,
    ): String =
        res.getString(
            when (reason) {
                UnavailableReason.FILE_MISSING -> R.string.unavailable_file_missing
                UnavailableReason.REMOVED_AT_SOURCE -> R.string.unavailable_removed
            },
        )

    /** The card's title: "Reel by <poster>" when the stored title is only the item's address. */
    fun title(
        res: Resources,
        item: FeedItem,
    ): String =
        // An album with no title tag: never its folder's or a file's name (feature 007 FR-010, FR-014).
        if (item.album?.titleMissing == true) {
            res.getString(R.string.album_unknown)
        } else {
            bylineTitle(res, item)
        }

    private fun bylineTitle(
        res: Resources,
        item: FeedItem,
    ): String =
        item.byline?.let { byline ->
            res.getString(
                when (byline.kind) {
                    BylineKind.REEL -> R.string.byline_reel
                    BylineKind.VIDEO -> R.string.byline_video
                    BylineKind.POST -> R.string.byline_post
                },
                byline.name,
            )
        } ?: item.title

    /**
     * The card as one screen-reader entry (FR-017): title, kind, source, length, progress, saved
     * time, then "has notes" and "unavailable" when they apply.
     */
    fun label(
        res: Resources,
        item: FeedItem,
        saved: SavedAgo = item.savedAgo,
    ): String =
        item.show?.let { ShowText.label(res, title(res, item), it, item.length) }
            ?: item.album?.let {
                listOfNotNull(
                    title(res, item),
                    res.getString(if (it.isMusic) R.string.album_kind_music else R.string.album_kind_audio),
                    albumDetails(res, it),
                    item.length?.let { l ->
                        spokenLength(res, l)
                    },
                ).joinToString(", ")
            }
            ?: listOfNotNull(
                title(res, item),
                kind(res, item.kind),
                source(res, item.source.icon),
                item.length?.let { spokenLength(res, it) },
                progress(res, item.kind, item.progress),
                saved(res, saved),
                res.getString(R.string.has_notes).takeIf { item.hasNotes },
                res.getString(R.string.unavailable).takeIf { item.availability is FeedAvailability.Unavailable },
            ).joinToString(", ")

    /** "The Fixtures · 1987 · 12 tracks" (feature 007 FR-020). */
    fun albumDetails(
        res: Resources,
        album: AlbumSummary,
    ): String =
        listOfNotNull(
            MusicText.artist(res, album.artist, album.artistKind),
            album.year?.toString(),
            res.getQuantityString(R.plurals.album_tracks, album.trackCount, album.trackCount),
        ).joinToString(" · ")

    private const val SECONDS_PER_HOUR = 3_600L
    private const val SECONDS_PER_MINUTE = 60L
    private const val PERCENT = 100
}
