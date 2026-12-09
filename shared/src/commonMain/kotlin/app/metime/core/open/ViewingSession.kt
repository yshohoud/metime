package app.metime.core.open

import app.metime.core.feed.ChangeResult
import app.metime.core.feed.LibraryItems
import app.metime.core.feed.storageWrite
import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.ItemState
import app.metime.core.logging.coreLog
import app.metime.core.open.sources.SourceProfile
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * One opening of one item, from open to close (research R6, contracts/open-api.md). The viewer
 * reports facts; the session applies the spec's rules:
 *
 * - time spent is the time the viewer was on screen with the app in the foreground, marked as
 *   estimated, and recorded on close when at least 2 seconds (FR-004). It's never
 *   worked out from a player's events (research R11);
 * - an unplayed page or post becomes in progress once one opening has been on screen for
 *   [LibraryItems.ENGAGED_SECONDS] (FR-042); videos and episodes don't, since they become in
 *   progress only from playback progress;
 * - a player's position is saved at most every [SAVE_EVERY_MILLIS], and at pause, hide and close
 *   (FR-022); playing to the end finishes the item (FR-023); a live stream keeps no place;
 * - what a player reports is stamped with when it last reported, for the 30-day expiry (R11);
 * - nothing is written after close, for an item deleted while open, or once the core has closed.
 *
 * Time counts only between [shown] and [hidden]/[close]: the viewer calls [shown] when it appears,
 * including for a [OpenResult.Reopened] session. All state changes run on the library dispatcher,
 * one at a time (single owner, Constitution VIII).
 */
class ViewingSession internal constructor(
    private val opener: ItemOpener,
    val itemId: String,
    private val kind: ItemKind,
    private val profile: SourceProfile,
    val plan: ViewerPlan,
) {
    private var shownSince: Long? = null
    private var visibleMillis = 0L
    private var closed = false

    private val tracksPlayback = (plan as? ViewerPlan.Embedded)?.tracksPlayback == true
    private var live = false
    private var position: Double? = null

    /** Feature 006: where the player last said it was, for a playlist's Previous (FR-043); null if unknown. */
    val positionSeconds: Long? get() = position?.toLong()
    private var lastSaveAt: Long? = null

    /** A length the player reported once; a second, equal report confirms it (a growing one means live). */
    private var reportedLength: Double? = null
    private var lengthConfirmed = false

    /**
     * Whether playing since the item became finished allows putting it back in progress (a replay).
     * Off after the end or "Mark as finished", so a later save never undoes them (batch 3 review).
     */
    private var mayRestart = false

    /**
     * Marked finished while playing, and not paused since: the player's "playing" reports then mean
     * it came back from buffering, not that the user played it again (tester's report, 2026-12-02).
     */
    private var playingThroughFinish = false

    /** Pages and posts only: a player tracks its own progress, and a video in a browser has none (FR-042). */
    private val countsReadingAsStarted =
        !tracksPlayback &&
            // A player that reports no playback (Facebook's) counts as reading, whatever the kind (FR-033).
            (
                plan is ViewerPlan.Embedded ||
                    kind != ItemKind.Video &&
                    kind != ItemKind.PodcastEpisode &&
                    kind != ItemKind.LocalMedia
            )
    private val writes = SessionWrites(opener, itemId, profile.key, profile.keepsListeningRecord)

    /** The viewer is on screen (it appeared, the app came back to the foreground, the custom tab showed). */
    @Throws(Exception::class)
    suspend fun shown(at: Long = opener.now()) =
        withContext(opener.dispatcher) {
            if (isActive && shownSince == null) shownSince = at
        }

    /** The viewer stopped being visible (app to the background, screen locked, custom tab hidden). */
    @Throws(Exception::class)
    suspend fun hidden(at: Long = opener.now()) =
        withContext(opener.dispatcher) {
            if (!isActive) return@withContext
            pause(at)
            saveProgress(at)
            write { if (countsReadingAsStarted) writes.startIfEngaged(visibleMillis) }
        }

    /**
     * A raw message from the embed page (contracts/embed-bridge.md). Returns what the viewer should
     * show. Messages that don't parse are dropped (FR-052).
     */
    @Throws(Exception::class)
    suspend fun playerMessage(
        json: String,
        at: Long = opener.now(),
    ): ViewerUpdate =
        withContext(opener.dispatcher) {
            if (!isActive) return@withContext ViewerUpdate.None
            val event = PlayerEvents.parse(json)
            if (event == null) {
                coreLog.w { "A player message was dropped" }
                return@withContext ViewerUpdate.None
            }
            when (event) {
                is PlayerEvent.Error -> return@withContext ViewerUpdate.CantShow(
                    event.kind,
                    profile.fallbacks(event.kind),
                )
                // A post reports only that it loaded: Ready, so the viewer clears an earlier timeout message.
                is PlayerEvent.Ready -> if (!tracksPlayback) return@withContext ViewerUpdate.Ready
                else -> if (!tracksPlayback) return@withContext ViewerUpdate.None
            }
            onPlayer(event, at)
        }

    /**
     * The viewer closed. Writes time spent, progress and state; nothing is written afterwards. Runs
     * even if the caller is cancelled, so a session never stays open by accident.
     */
    @Throws(Exception::class)
    suspend fun close(at: Long = opener.now()) =
        withContext(opener.dispatcher + NonCancellable) {
            if (!isActive) return@withContext
            pause(at)
            saveProgress(at)
            closed = true
            opener.closed(this@ViewingSession)
            if (!isLiveOrLog()) return@withContext
            // Time spent first, on its own: an older row failing a newer rule on the state change
            // mustn't lose it (batch 1 review).
            write { writes.recordTimeSpent(visibleMillis, at) }
            write { if (countsReadingAsStarted) writes.startIfEngaged(visibleMillis) }
        }

    /** The address "Open in <app>" opens, or null when the source has no app; at the player's place. */
    fun appAddress(): String? =
        when (plan) {
            is ViewerPlan.InAppBrowser -> plan.app?.addressFor(plan.url, null)
            // Before the player reports, the place it was opened at (FR-055, FR-025).
            is ViewerPlan.Embedded ->
                plan.app?.addressFor(plan.url, position?.toLong() ?: plan.startAtSeconds.takeIf { it > 0 })
            is ViewerPlan.NotOpenable -> null
        }

    /**
     * "Mark as finished" from the viewer (FR-041): finished, and nothing this session saves later
     * puts it back in progress unless it's played again.
     */
    @Throws(Exception::class)
    suspend fun markFinished(at: Long = opener.now()): ChangeResult =
        withContext(opener.dispatcher) {
            if (!isActive) return@withContext ChangeResult.NotFound
            position = null
            mayRestart = false
            playingThroughFinish = true
            var result: ChangeResult = ChangeResult.Failed(app.metime.core.capture.CaptureFailure.STORAGE_ERROR)
            storageWrite(opener.isCorruption, { result = ChangeResult.Failed(it) }) {
                opener.connection.database.transaction { result = writes.markFinished(at) }
            }
            result
        }

    /**
     * The page to load again ("Try again"), starting where the player last was, so a reload never
     * starts over and saves an earlier place over a later one (batch 3 review).
     */
    @Throws(Exception::class)
    suspend fun reloadPage(): EmbedPage? =
        withContext(opener.dispatcher) {
            val embedded = plan as? ViewerPlan.Embedded ?: return@withContext null
            var page: EmbedPage = embedded.page
            write {
                val item = writes.liveItem() ?: return@write
                val place = position?.toLong()?.takeIf { it > 0 } ?: return@write
                val resumed = item.copy(state = ItemState.InProgress, progressSeconds = place)
                (profile.viewerFor(resumed, opener.context) as? ViewerPlan.Embedded)?.let { page = it.page }
            }
            page
        }

    /** The core closed: drop this session without writing (its library connection is closing). */
    internal fun abandon() {
        closed = true
        shownSince = null
    }

    private fun onPlayer(
        event: PlayerEvent,
        at: Long,
    ): ViewerUpdate {
        when (event) {
            // A length of 0 at ready only means it isn't known yet (YouTube's getDuration).
            is PlayerEvent.Ready -> return ViewerUpdate.Ready
            is PlayerEvent.Playing -> {
                position = event.positionSeconds
                if (!playingThroughFinish) mayRestart = true
                if (lastSaveAt == null) lastSaveAt = at
            }
            is PlayerEvent.Position -> {
                position = event.positionSeconds
                event.durationSeconds?.let { length(it, at) }
                val since = lastSaveAt
                if (since == null) {
                    lastSaveAt = at
                } else if (at - since >= SAVE_EVERY_MILLIS) {
                    saveProgress(at)
                }
            }
            is PlayerEvent.Paused -> {
                position = event.positionSeconds
                playingThroughFinish = false
                saveProgress(at)
            }
            PlayerEvent.Ended -> {
                position = null
                mayRestart = false
                playingThroughFinish = false
                write { writes.finish(at) }
                return ViewerUpdate.Finished
            }
            is PlayerEvent.Error -> Unit // Handled before.
        }
        return ViewerUpdate.None
    }

    private val isActive: Boolean get() = !closed && !opener.isClosed

    private fun pause(at: Long) {
        shownSince?.let { visibleMillis += (at - it).coerceAtLeast(0) }
        shownSince = null
    }

    private fun isLiveOrLog(): Boolean {
        var found = false
        write { found = writes.liveItem() != null }
        return found
    }

    /** Saves the player's place (FR-022); a live stream keeps none. */
    private fun saveProgress(at: Long) {
        val seconds = position?.toLong() ?: return
        if (!tracksPlayback || live) return
        lastSaveAt = at
        // A stream's length isn't known until reported twice: no place for an item without a length yet.
        write { writes.savePlace(seconds, at, mayRestart, lengthConfirmed) }
    }

    /**
     * A length reported with the player's place: a length that grows between reports is a live
     * stream, which keeps no place; one reported the same twice replaces the saved length.
     */
    private fun length(
        seconds: Double,
        at: Long,
    ) {
        if (seconds < 1.0 || live) return
        val previous = reportedLength
        reportedLength = seconds
        when {
            previous == null -> Unit
            seconds > previous + 1.0 -> live = true
            kotlin.math.abs(seconds - previous) < 1.0 -> {
                lengthConfirmed = true
                write { writes.correctLength(seconds, at) }
            }
        }
    }

    /** A failed write is logged by kind and never stops the viewer (contracts/open-api.md Errors). */
    private fun write(block: () -> Unit) {
        storageWrite(opener.isCorruption, { coreLog.w { "Viewing couldn't be recorded ($it)" } }) {
            opener.connection.database.transaction { block() }
        }
    }

    internal companion object {
        const val PLAYER_DATA_AT = "playerDataAt"
        private const val SAVE_EVERY_MILLIS = 10_000L
    }
}
