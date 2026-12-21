package app.metime.core.listen

import app.metime.core.feed.storageWrite
import app.metime.core.library.LibraryConnection
import app.metime.core.library.model.EventType
import app.metime.core.library.model.ItemState
import app.metime.core.logging.coreLog
import app.metime.core.shows.PlaybackFailure
import app.metime.core.shows.ShowsRepository
import app.metime.core.shows.episodeEvent
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One playing of one episode (contracts/shows-api.md `ListeningSession`, research R8). The player
 * reports facts; the session applies the rules:
 *
 * - the first start records one `opened` event and marks the episode not new;
 * - progress is written every [ListeningRules.SAVE_EVERY_MILLIS] while playing and at every pause
 *   and stop; the episode is in progress once it has played [ListeningRules.ENGAGED_MILLIS];
 * - the end, or a stop near it ([ListeningRules.isAtEnd]), finishes it and resets its place (FR-043);
 * - listening time is wall time while playing, recorded at each pause, stop and end when at least
 *   [ListeningRules.TIME_SPENT_MIN_MILLIS], not estimated (FR-045);
 * - the player's length replaces a missing or different feed length.
 *
 * Facts are queued to the library thread in the order they arrive, stamped with when they arrived;
 * after the session closes (another episode started, the end, a stop) they're ignored.
 */
@Suppress("TooManyFunctions") // The contract's player facts, and the rules they drive, in one owner.
class ListeningSession internal constructor(
    private val listening: Listening,
    val episodeId: String,
    private val showId: String,
    private var state: ItemState,
    private var durationSeconds: Long?,
    internal val nowPlaying: NowPlaying,
) {
    private var closed = false
    private var opened = false
    private var playingSince: Long? = null
    private var playedMillis = 0L

    /** Everything played this session, for the 10 s rule; pauses don't reset it (US1 review). */
    private var sessionPlayedMillis = 0L
    private var lastSaveAt: Long? = null
    private var position: Long? = null
    private var lengthReported = false

    /** Playback started, or resumed, at [atSeconds]. */
    fun started(atSeconds: Long) =
        fact { at ->
            position = atSeconds
            if (playingSince == null) playingSince = at
            if (lastSaveAt == null) lastSaveAt = at
            if (!opened) {
                opened = true
                write {
                    event(EventType.Opened, at, null)
                    database.feedEpisodeQueries.markSeen(episodeId)
                    ShowsRepository(this).recount(showId)
                }
            }
            listening.started(this)
        }

    /** About once a second while playing; [durationSeconds] once the player knows it. */
    fun position(
        seconds: Long,
        durationSeconds: Long?,
    ) = fact { at ->
        position = seconds
        durationSeconds?.let { length(it, at) }
        val since = lastSaveAt
        if (playingSince != null && (since == null || at - since >= ListeningRules.SAVE_EVERY_MILLIS)) save(at)
    }

    fun paused(atSeconds: Long) =
        fact { at ->
            position = atSeconds
            stopClock(at)
            save(at)
            recordTime(at)
        }

    /** The player reached the end. */
    fun ended() = fact { at -> finish(at) }

    /** The player gave up; the place is kept. */
    fun failed(kind: PlaybackFailure) =
        fact { at ->
            coreLog.w { "Playback failed: $kind" }
            close(at)
        }

    /** The user closed the player, or another episode started. Near the end, that's the end. */
    fun stopped(atSeconds: Long) =
        fact { at ->
            position = atSeconds
            if (ListeningRules.isAtEnd(atSeconds, durationSeconds)) finish(at) else close(at)
        }

    /** "Mark as finished" in the player. */
    fun markFinished() = fact { at -> finish(at) }

    /** Waits until every fact so far is applied (tests, and the apps before reading the episode). */
    @Throws(Exception::class)
    suspend fun settled() = withContext(listening.dispatcher) { }

    /** Called on the library thread: saves the place and the time, and closes. */
    internal fun close(at: Long) {
        if (closed) return
        stopClock(at)
        save(at)
        recordTime(at)
        closed = true
        listening.ended(this)
    }

    internal fun abandon() {
        closed = true
    }

    private fun fact(block: (Long) -> Unit) {
        val at = listening.now()
        listening.scope.launch { if (!closed) block(at) }
    }

    private fun stopClock(at: Long) {
        playingSince?.let {
            val played = (at - it).coerceAtLeast(0)
            playedMillis += played
            sessionPlayedMillis += played
        }
        playingSince = null
    }

    private fun playedBy(at: Long): Long = playedMillis + (playingSince?.let { (at - it).coerceAtLeast(0) } ?: 0)

    private fun save(at: Long) {
        val seconds = position ?: return
        lastSaveAt = at
        val sessionPlayed = sessionPlayedMillis + (playingSince?.let { (at - it).coerceAtLeast(0) } ?: 0)
        // Unplayed or finished, an episode keeps a place once this session has played it for 10 s:
        // a replayed finished episode is in progress again (as feature 004's viewing, US1 review).
        val started = sessionPlayed >= ListeningRules.ENGAGED_MILLIS && state != ItemState.InProgress
        if (started) state = ItemState.InProgress
        if (state != ItemState.InProgress) return
        write {
            database.feedEpisodeQueries.setPlayback(state.raw, seconds.coerceAtLeast(0), at, episodeId)
            // The show's own row, so a Library filtered by status reads again (feature 002 FR-020): once,
            // not with every save of the place.
            if (started) ShowsRepository(this).recount(showId)
        }
    }

    private fun finish(at: Long) {
        stopClock(at)
        recordTime(at)
        state = ItemState.Finished
        position = null
        write {
            database.feedEpisodeQueries.setPlayback(ItemState.Finished.raw, 0, at, episodeId)
            event(EventType.Finished, at, null)
            ShowsRepository(this).recount(showId)
        }
        closed = true
        listening.ended(this)
    }

    /** Records the listening since the last record, when long enough (FR-045). */
    private fun recordTime(at: Long) {
        val millis = playedBy(at)
        playedMillis = 0
        if (millis < ListeningRules.TIME_SPENT_MIN_MILLIS) return
        write { event(EventType.TimeSpent, at, millis / MILLIS_PER_SECOND) }
    }

    private fun length(
        seconds: Long,
        at: Long,
    ) {
        if (lengthReported || seconds <= 0) return
        lengthReported = true
        if (seconds == durationSeconds) return
        durationSeconds = seconds
        write { database.feedEpisodeQueries.setDuration(seconds, at, episodeId) }
    }

    private fun LibraryConnection.event(
        type: EventType,
        at: Long,
        seconds: Long?,
    ) = episodeEvent(showId, episodeId, type, at, seconds)

    /**
     * A failed write is logged by kind and never stops playback (contracts/shows-api.md Errors). An
     * episode a feed check removed meanwhile gets nothing written (US1 review).
     */
    private fun write(block: LibraryConnection.() -> Unit) {
        val connection = listening.library() ?: return
        if (connection.database.feedEpisodeQueries
                .selectById(episodeId)
                .executeAsOneOrNull() == null
        ) {
            closed = true
            listening.ended(this)
            return
        }
        storageWrite(listening.isCorruption, { coreLog.w { "Listening couldn't be recorded ($it)" } }) {
            connection.database.transaction { connection.block() }
        }
    }

    private companion object {
        const val MILLIS_PER_SECOND = 1_000L
    }
}
