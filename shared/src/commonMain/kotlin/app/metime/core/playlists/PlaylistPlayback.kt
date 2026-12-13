package app.metime.core.playlists

import app.metime.core.capture.CaptureFailure
import app.metime.core.feed.storageWrite
import app.metime.core.library.LibraryConnection
import app.metime.core.logging.coreLog
import app.metime.core.platform.PlatformServices
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * The one live play-through (contracts/playlists-api.md `PlaylistPlayback`, research R6). The apps
 * carry out [state]'s step and report what happens; every rule about what plays next lives here and
 * in [PlaylistQueue]. All state changes on the library thread. The place is written to the
 * playlist at every step (playlist.resume_entry_id, playlist.play_from_start), so Play continues
 * there after a stop, a restart or something else playing (FR-040, FR-048).
 */
@Suppress("TooManyFunctions") // The contract's members and their private steps, in one owner.
class PlaylistPlayback internal constructor(
    private val platform: PlatformServices,
    private val dispatcher: CoroutineDispatcher,
    private val connection: () -> LibraryConnection?,
    private val classifier: () -> EntryClassifier?,
    /** "Play next automatically" (settings): off, an item that ends stops the playlist at the next. */
    private val autoPlayNext: () -> Boolean = { true },
) {
    private val live = MutableStateFlow<PlayThrough?>(null)

    /** Null when no playlist plays. */
    val state: StateFlow<PlayThrough?> = live.asStateFlow()

    /** What [state] doesn't show: the entry's stored position, to find the next after it was moved or removed. */
    private var currentPosition: Long = -1
    private var currentTarget: PlaylistTarget? = null

    /** MeTime is in front (R7); a video or page waits while it isn't. */
    private var inFront = true

    private fun now(): Long = platform.clock.now().toEpochMilliseconds()

    private fun repository(): PlaylistsRepository? = connection()?.let { PlaylistsRepository(it, ::now) }

    private fun isCorruption(e: Throwable) = platform.databaseDrivers.isCorruption(e)

    /** Plays [playlistId] (FR-040): from [fromEntryId], from the first entry, or where it left off. */
    @Throws(Exception::class)
    suspend fun play(
        playlistId: String,
        fromEntryId: String? = null,
        fromBeginning: Boolean = false,
    ): PlaylistPlayResult =
        withContext(dispatcher) {
            storageWrite<PlaylistPlayResult>(::isCorruption, { PlaylistPlayResult.Failed(it) }) {
                val repo = repository() ?: return@storageWrite PlaylistPlayResult.Failed(CaptureFailure.STORAGE_ERROR)
                val name = repo.liveName(playlistId) ?: return@storageWrite PlaylistPlayResult.NotFound
                val rows = repo.queue(playlistId)
                val entries = rows.map { PlaylistQueue.Entry(it.id, it.position, it.isFinished) }
                val unavailable = unavailableCheck(rows)
                val start =
                    PlaylistQueue.start(entries, fromEntryId, fromBeginning, repo.resumePlace(playlistId), unavailable)
                val result =
                    when (start) {
                        PlaylistQueue.Start.Empty -> PlaylistPlayResult.Empty
                        PlaylistQueue.Start.AllFinished -> PlaylistPlayResult.AllFinished
                        PlaylistQueue.Start.NothingPlayable -> PlaylistPlayResult.NothingPlayable
                        is PlaylistQueue.Start.At -> {
                            goTo(repo, playlistId, name, rows, start.index, start.fromBeginning)
                            PlaylistPlayResult.Started
                        }
                    }
                coreLog.i { "Playlist play: ${result::class.simpleName}" }
                result
            }
        }

    /** Next (FR-042): the following unfinished entry, or the end. */
    @Throws(Exception::class)
    suspend fun next() = withContext(dispatcher) { advance() }

    /**
     * [target] reached its end (005 ended, 004 `ViewerUpdate.Finished`). It must be the current
     * entry's: a late or repeated report about an item already left changes nothing.
     */
    @Throws(Exception::class)
    suspend fun itemEnded(target: PlaylistTarget) =
        withContext(dispatcher) {
            val step = live.value?.step ?: return@withContext
            if (target != currentTarget) return@withContext
            // Only players report an end; a page waits for Next.
            if (step is PlayStep.Listen || step is PlayStep.Watch) advance(play = autoPlayNext())
        }

    /** [target], the current entry, can't be played (FR-046): the playlist passes over it to the next. */
    @Throws(Exception::class)
    suspend fun itemFailed(target: PlaylistTarget) =
        withContext(dispatcher) {
            if (live.value == null || target != currentTarget) return@withContext
            coreLog.i { "Playlist item couldn't play; passed over" }
            advance()
        }

    /**
     * Previous (FR-043): within the first [PlaylistQueue.RESTART_WITHIN_SECONDS] seconds, the entry
     * before; otherwise the app plays the current item from its start (the returned [PlaylistBack.RESTART]).
     */
    @Throws(Exception::class)
    suspend fun previous(positionSeconds: Long): PlaylistBack =
        withContext(dispatcher) {
            val current = live.value ?: return@withContext PlaylistBack.NONE
            if (current.step == PlayStep.Ended) return@withContext PlaylistBack.NONE
            storageWrite(::isCorruption, { PlaylistBack.NONE }) {
                val repo = repository() ?: return@storageWrite PlaylistBack.NONE
                val rows = repo.queue(current.playlistId)
                val entries = rows.map { PlaylistQueue.Entry(it.id, it.position, it.isFinished) }
                // The current entry's place as it is now: a reorder while playing counts (FR-049).
                rows.firstOrNull { it.id == current.entryId }?.let { currentPosition = it.position }
                when (
                    val back =
                        PlaylistQueue.previous(
                            entries,
                            currentPosition,
                            positionSeconds,
                            unavailableCheck(rows),
                        )
                ) {
                    PlaylistQueue.Back.Restart -> PlaylistBack.RESTART
                    is PlaylistQueue.Back.To -> {
                        goTo(repo, current.playlistId, current.playlistName, rows, back.index, current.fromBeginning)
                        PlaylistBack.WENT_BACK
                    }
                }
            }
        }

    /** The app opened the current entry in its source's app: it waits for Next in MeTime (FR-041). */
    @Throws(Exception::class)
    suspend fun handedOff() =
        withContext(dispatcher) {
            live.value?.let { if (it.step != PlayStep.Ended) live.value = it.copy(handedOff = true) }
        }

    /** MeTime came to or left the front (R7): a waiting video or page opens once it's back. */
    @Throws(Exception::class)
    suspend fun foreground(isInFront: Boolean) =
        withContext(dispatcher) {
            inFront = isInFront
            val current = live.value ?: return@withContext
            val waiting = current.step as? PlayStep.WaitingInBackground ?: return@withContext
            if (isInFront) live.value = current.copy(step = stepFor(waiting.target, inFront = true), startId = ++starts)
        }

    /** Stops, keeping the place (FR-048). */
    @Throws(Exception::class)
    suspend fun stop() = withContext(dispatcher) { stopNow() }

    /**
     * Something outside the playlist starts (an episode or item from the Library or a show): the
     * playlist stops at its place (FR-048). The playlist's own starts pass. Called on the library thread.
     */
    internal fun startingOutside(target: PlaylistTarget) {
        val current = live.value ?: return
        if (current.step != PlayStep.Ended && target == currentTarget) return
        stopNow()
    }

    /** The playing playlist was deleted (Story 5): it stops. Called on the library thread. */
    internal fun playlistDeleted(playlistId: String) {
        if (live.value?.playlistId == playlistId) stopNow()
    }

    /** The core is closing: nothing plays. */
    internal fun abandon() {
        live.value = null
        currentTarget = null
    }

    /** Counts starts, for [PlayThrough.startId]. Library thread only. */
    private var starts = 0L

    private fun stopNow() {
        if (live.value != null) coreLog.i { "Playlist stopped" }
        live.value = null
        currentTarget = null
        currentPosition = -1
    }

    /** To the next entry: played, or with [play] false only kept as the place Play continues from. */
    private fun advance(play: Boolean = true) {
        val current = live.value ?: return
        if (current.step == PlayStep.Ended) return
        storageWrite(::isCorruption, { }) {
            val repo = repository() ?: return@storageWrite
            if (repo.liveName(current.playlistId) == null) return@storageWrite stopNow()
            val rows = repo.queue(current.playlistId)
            val entries = rows.map { PlaylistQueue.Entry(it.id, it.position, it.isFinished) }
            val unavailable = unavailableCheck(rows)
            val stillThere = rows.any { it.id == current.entryId }
            val next =
                if (stillThere) {
                    val position = rows.first { it.id == current.entryId }.position
                    PlaylistQueue.next(entries, position, current.fromBeginning, unavailable)
                } else {
                    PlaylistQueue.nextAfterRemoved(entries, currentPosition, current.fromBeginning, unavailable)
                }
            if (!play) {
                val resumeAt = next?.let { rows[it].id }
                repo.setResumePlace(current.playlistId, resumeAt, resumeAt != null && current.fromBeginning)
                coreLog.i { "Playlist item ended; stopped (Play next automatically is off)" }
                stopNow()
            } else if (next == null) {
                repo.setResumePlace(current.playlistId, null, false)
                currentTarget = null
                live.value =
                    current.copy(
                        entryId = null,
                        step = PlayStep.Ended,
                        handedOff = false,
                        count = rows.size,
                        startId = ++starts,
                    )
                coreLog.i { "Playlist ended" }
            } else {
                goTo(repo, current.playlistId, current.playlistName, rows, next, current.fromBeginning)
            }
        }
    }

    private fun goTo(
        repo: PlaylistsRepository,
        playlistId: String,
        name: String,
        rows: List<PlaylistsRepository.QueueRow>,
        index: Int,
        fromBeginning: Boolean,
    ) {
        val row = rows[index]
        repo.setResumePlace(playlistId, row.id, fromBeginning)
        currentPosition = row.position
        currentTarget = row.target
        live.value =
            PlayThrough(
                playlistId = playlistId,
                playlistName = name,
                entryId = row.id,
                index = index,
                count = rows.size,
                fromBeginning = fromBeginning,
                step = stepFor(row.target, inFront),
                startId = ++starts,
            )
    }

    private fun stepFor(
        target: PlaylistTarget,
        inFront: Boolean,
    ): PlayStep {
        val classified = classifier()?.classify(target) ?: EntryClassifier.Classified(PlaysAs.OPEN_AND_WAIT, "")
        return when (classified.playsAs) {
            PlaysAs.LISTEN -> PlayStep.Listen((target as PlaylistTarget.Episode).episodeId)
            PlaysAs.WATCH, PlaysAs.OPEN_AND_WAIT, PlaysAs.UNAVAILABLE ->
                when {
                    !inFront -> PlayStep.WaitingInBackground(target, classified.title)
                    classified.playsAs == PlaysAs.WATCH -> PlayStep.Watch((target as PlaylistTarget.Item).itemId)
                    else -> PlayStep.OpenAndWait(target)
                }
        }
    }

    /** Whether an entry can't be opened, worked out only for the entries the queue looks at. */
    private fun unavailableCheck(rows: List<PlaylistsRepository.QueueRow>): (PlaylistQueue.Entry) -> Boolean {
        val targets = rows.associate { it.id to it.target }
        val cache = HashMap<String, Boolean>()
        val classify = classifier()
        return { entry ->
            cache.getOrPut(entry.id) {
                val target = targets[entry.id]
                target == null || classify?.classify(target)?.playsAs == PlaysAs.UNAVAILABLE
            }
        }
    }
}

/** What Previous did (FR-043). */
enum class PlaylistBack {
    /** Went to the entry before: its step is in [PlaylistPlayback.state]. */
    WENT_BACK,

    /** Play the current item again from its start. */
    RESTART,

    /** Nothing is playing. */
    NONE,
}
