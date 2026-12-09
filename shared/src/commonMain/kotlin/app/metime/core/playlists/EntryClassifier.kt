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
        if (item.deletedAt != null || item.kind == ItemKind.Show) return Classified(PlaysAs.UNAVAILABLE, item.title)
        val playsAs =
            when (val plan = opener?.planFor(item)) {
                null -> PlaysAs.OPEN_AND_WAIT
                is ViewerPlan.NotOpenable -> PlaysAs.UNAVAILABLE
                is ViewerPlan.Embedded -> if (plan.tracksPlayback) PlaysAs.WATCH else PlaysAs.OPEN_AND_WAIT
                is ViewerPlan.InAppBrowser -> PlaysAs.OPEN_AND_WAIT
            }
        return Classified(playsAs, item.title)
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
        val playable = row.media_url != null && (media == MediaKind.AUDIO || media == MediaKind.VIDEO)
        val playsAs =
            when {
                !blog && playable -> PlaysAs.LISTEN
                row.content != null || row.web_url != null -> PlaysAs.OPEN_AND_WAIT
                else -> PlaysAs.UNAVAILABLE
            }
        return Classified(playsAs, row.title)
    }
}
