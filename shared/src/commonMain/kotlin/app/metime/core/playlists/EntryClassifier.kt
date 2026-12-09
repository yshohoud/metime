package app.metime.core.playlists

import app.metime.core.library.LibraryConnection
import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.toDomain
import app.metime.core.open.ItemOpener
import app.metime.core.open.ViewerPlan
import app.metime.core.shows.MediaKind
import app.metime.core.shows.ShowType

/**
 * How an entry plays (research R2): an episode with a file is listened to; a player in the embed
 * viewer is watched to its end; anything else opens and waits for Next; what can't open is passed
 * over. Runs on the library thread.
 */
internal class EntryClassifier(
    private val connection: LibraryConnection,
    private val opener: ItemOpener?,
) {
    data class Classified(
        val playsAs: PlaysAs,
        /** For "Up next" while waiting in the background; never logged. */
        val title: String,
    ) {
        override fun toString(): String = "Classified($playsAs)"
    }

    fun classify(target: PlaylistTarget): Classified =
        when (target) {
            is PlaylistTarget.Item -> item(target.itemId)
            is PlaylistTarget.Episode -> episode(target.episodeId)
        }

    private fun item(itemId: String): Classified {
        val row =
            connection.database.contentItemQueries
                .selectById(itemId)
                .executeAsOneOrNull() ?: return Classified(PlaysAs.UNAVAILABLE, "")
        val item = row.toDomain()
        return Classified(item(item), item.title)
    }

    /** An item already read (a page of entries reads them together). */
    fun item(item: app.metime.core.library.model.ContentItem): PlaysAs {
        if (item.deletedAt != null || item.kind == ItemKind.Show) return PlaysAs.UNAVAILABLE
        return when (val plan = opener?.planFor(item)) {
            null -> PlaysAs.OPEN_AND_WAIT
            is ViewerPlan.NotOpenable -> PlaysAs.UNAVAILABLE
            is ViewerPlan.Embedded -> if (plan.tracksPlayback) PlaysAs.WATCH else PlaysAs.OPEN_AND_WAIT
            is ViewerPlan.InAppBrowser -> PlaysAs.OPEN_AND_WAIT
        }
    }

    private fun episode(episodeId: String): Classified {
        val row =
            connection.database.feedEpisodeQueries
                .selectById(episodeId)
                .executeAsOneOrNull() ?: return Classified(PlaysAs.UNAVAILABLE, "")
        val media = MediaKind.from(row.media_type)
        // A blog's post opens as a post even with an audio file, as from its show (Shows.openEpisode).
        val blog =
            connection.database.feedShowQueries
                .selectById(row.show_id)
                .executeAsOneOrNull()
                ?.show_type == ShowType.BLOG.raw
        return Classified(
            episode(row.media_url != null, media, blog, row.content != null || row.web_url != null),
            row.title,
        )
    }

    /** An episode from what's already read: a blog's post opens as a post even with a file (Shows.openEpisode). */
    fun episode(
        hasMedia: Boolean,
        media: MediaKind?,
        blog: Boolean,
        hasText: Boolean,
    ): PlaysAs {
        val playable = hasMedia && (media == MediaKind.AUDIO || media == MediaKind.VIDEO)
        return when {
            !blog && playable -> PlaysAs.LISTEN
            hasText -> PlaysAs.OPEN_AND_WAIT
            else -> PlaysAs.UNAVAILABLE
        }
    }
}
