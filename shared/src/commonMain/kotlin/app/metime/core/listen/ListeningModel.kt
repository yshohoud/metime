package app.metime.core.listen

import app.metime.core.shows.MediaKind
import app.metime.core.shows.NotPlayableReason

/** What playing an episode needs (contracts/shows-api.md `PlayPlan`). */
sealed interface PlayPlan {
    data class Stream(
        val session: ListeningSession,
        /** https only. */
        val mediaUrl: String,
        val kind: MediaKind,
        /** The saved place less [ListeningRules.RESUME_BACK_SECONDS], never below 0 (research R8). */
        val startAtSeconds: Long,
        /** The only host the show's credentials may be sent to (research R5); null without credentials. */
        val signInHost: String?,
        /** The show, whose credentials the player reads for [signInHost] (R9). */
        val showId: String,
        val title: String,
        val showTitle: String,
        val artworkUrl: String?,
    ) : PlayPlan {
        override fun toString(): String = "Stream($kind, start=$startAtSeconds)"
    }

    data class NotPlayable(
        val reason: NotPlayableReason,
        val webUrl: String?,
    ) : PlayPlan {
        override fun toString(): String = "NotPlayable($reason)"
    }
}

/** The episode playing, for the mini player and the lock screen. */
data class NowPlaying(
    val episodeId: String,
    val showId: String,
    val title: String,
    val showTitle: String,
    val artworkUrl: String?,
    val kind: MediaKind,
) {
    override fun toString(): String = "NowPlaying($kind)"
}

/** What follows an episode that ended (Play next automatically): the app decides whether it can play now. */
data class NextEpisode(
    val episodeId: String,
    /** A video waits for MeTime to be on screen (research R9): the app plays it only then. */
    val kind: MediaKind,
) {
    /** No id in logs (Constitution X). */
    override fun toString(): String = "NextEpisode($kind)"
}

/** The rules of research R8 that need no state. */
object ListeningRules {
    /** An episode in its show's display order (newest first), for [nextNewer]. */
    data class Queued(
        val id: String,
        val finished: Boolean,
        val playable: Boolean,
    )

    /**
     * After [episodeId] (Play next automatically): the nearest newer episode in [newestFirst] that
     * isn't finished and can play here; null at the newest, or when [episodeId] isn't there.
     */
    fun nextNewer(
        newestFirst: List<Queued>,
        episodeId: String,
    ): String? {
        val at = newestFirst.indexOfFirst { it.id == episodeId }
        if (at < 0) return null
        return newestFirst
            .subList(0, at)
            .lastOrNull { !it.finished && it.playable }
            ?.id
    }

    /** Played this long, an episode is in progress (as feature 004's 10 s rule). */
    const val ENGAGED_MILLIS = 10_000L

    /** Progress is written at most this often while playing, and at every pause and stop. */
    const val SAVE_EVERY_MILLIS = 10_000L

    /** Listening shorter than this isn't recorded as time spent (FR-045). */
    const val TIME_SPENT_MIN_MILLIS = 2_000L

    /** Resuming starts this far back (scenario 1.7). */
    const val RESUME_BACK_SECONDS = 5L

    private const val END_SECONDS = 15L
    private const val END_FRACTION = 0.02

    /**
     * Whether stopping at [positionSeconds] counts as the end: the last 15 s, or the last 2 % for
     * episodes over 12.5 minutes (where 2 % is more than 15 s).
     */
    fun isAtEnd(
        positionSeconds: Long,
        durationSeconds: Long?,
    ): Boolean {
        val duration = durationSeconds?.takeIf { it > 0 } ?: return false
        val window = maxOf(END_SECONDS.toDouble(), duration * END_FRACTION)
        return duration - positionSeconds <= window
    }

    fun startAt(
        progressSeconds: Long,
        finished: Boolean,
    ): Long = if (finished) 0 else (progressSeconds - RESUME_BACK_SECONDS).coerceAtLeast(0)
}
