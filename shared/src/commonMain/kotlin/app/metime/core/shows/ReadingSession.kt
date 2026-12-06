package app.metime.core.shows

import app.metime.core.feed.storageWrite
import app.metime.core.library.LibraryConnection
import app.metime.core.library.model.EventType
import app.metime.core.library.model.ItemState
import app.metime.core.logging.coreLog
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * One reading of a post (or file-less episode's text) in the reader, with feature 004's rules
 * applied to the episode (FR-042, FR-045): shown first, it's opened and no longer new; 10 s on
 * screen in all makes an unplayed one in progress; time on screen, at least 2 s, is recorded once
 * as an estimate when it closes, as feature 004's viewer does. Nothing is recorded after [close].
 */
class ReadingSession internal constructor(
    private val dispatcher: CoroutineDispatcher,
    private val connection: () -> LibraryConnection?,
    private val isCorruption: (Throwable) -> Boolean,
    private val now: () -> Long,
    val episodeId: String,
    private val showId: String,
) {
    private var shownSince: Long? = null
    private var visibleMillis = 0L
    private var opened = false
    private var closed = false

    /** The reader is on screen (it appeared, or the app came back). */
    @Throws(Exception::class)
    suspend fun shown(at: Long = now()) =
        withContext(dispatcher) {
            if (closed || shownSince != null) return@withContext
            shownSince = at
            if (!opened) {
                opened = true
                write {
                    episodeEvent(showId, episodeId, EventType.Opened, at)
                    database.feedEpisodeQueries.markSeen(episodeId)
                    ShowsRepository(this).recount(showId)
                }
            }
        }

    /** The reader stopped being visible (the app went to the background, a sheet covered it). */
    @Throws(Exception::class)
    suspend fun hidden(at: Long = now()) = withContext(dispatcher) { if (!closed) pause(at) }

    /** The reader closed: the time and the state are written; nothing afterwards. */
    @Throws(Exception::class)
    suspend fun close(at: Long = now()) =
        withContext(dispatcher + NonCancellable) {
            if (closed) return@withContext
            pause(at)
            closed = true
            val seconds = visibleMillis / MILLIS
            if (seconds >= MIN_TIME_SPENT_SECONDS) {
                write { episodeEvent(showId, episodeId, EventType.TimeSpent, at, seconds, estimated = true) }
            }
        }

    private fun pause(at: Long) {
        val since = shownSince ?: return
        shownSince = null
        val millis = (at - since).coerceAtLeast(0)
        visibleMillis += millis
        if (visibleMillis >= ENGAGED_MILLIS) {
            write {
                val episode = database.feedEpisodeQueries.selectById(episodeId).executeAsOneOrNull()
                if (episode?.state == ItemState.Unplayed.raw) {
                    database.feedEpisodeQueries.setPlayback(ItemState.InProgress.raw, 0, at, episodeId)
                    ShowsRepository(this).recount(showId)
                }
            }
        }
    }

    /** A failed write is logged by kind and never stops the reader; a removed post gets nothing. */
    private fun write(block: LibraryConnection.() -> Unit) {
        val library = connection() ?: return
        if (library.database.feedEpisodeQueries
                .selectById(episodeId)
                .executeAsOneOrNull() == null
        ) {
            closed = true
            return
        }
        storageWrite(isCorruption, { coreLog.w { "Reading couldn't be recorded ($it)" } }) {
            library.database.transaction { library.block() }
        }
    }

    private companion object {
        const val MILLIS = 1_000L

        // Feature 004's rules (SessionWrites, LibraryItems.ENGAGED_SECONDS), applied to an episode.
        const val MIN_TIME_SPENT_SECONDS = 2L
        const val ENGAGED_MILLIS = app.metime.core.feed.LibraryItems.ENGAGED_SECONDS * MILLIS
    }
}
