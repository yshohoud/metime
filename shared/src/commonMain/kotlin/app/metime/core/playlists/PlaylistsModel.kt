package app.metime.core.playlists

import app.metime.core.capture.CaptureFailure
import app.metime.core.feed.FeedItem

/*
 * Feature 006 (data-model.md "Domain", contracts/playlists-api.md). Names carry a Playlist prefix
 * where the contract's short names (Playlist, PlaylistEntry, DeleteResult…) would clash in Swift
 * with the library's stored rows and other features' results.
 */

/** What a playlist entry holds: a Library item or a show's episode or post (FR-014). */
sealed interface PlaylistTarget {
    data class Item(
        val itemId: String,
    ) : PlaylistTarget

    data class Episode(
        val episodeId: String,
    ) : PlaylistTarget
}

/** How an entry plays in a play-through (research R2). */
enum class PlaysAs {
    /** An episode with an audio or video file: MeTime's player, next/previous on system controls. */
    LISTEN,

    /** A video or song in the embed viewer, which reports when it ends. */
    WATCH,

    /** An article, post or link: opened as from the Library; waits for Next. */
    OPEN_AND_WAIT,

    /** Can't be opened (marked unavailable, a local file): passed over. */
    UNAVAILABLE,
}

/** A live playlist as the Playlists tab shows it (FR-002). */
data class PlaylistSummary(
    val id: String,
    val name: String,
    /** Visible entries only (data-model.md "Visibility"). */
    val entryCount: Int,
    /** Null unless every visible entry's length is known. */
    val totalSeconds: Long?,
    /** The first visible entry's picture address, or null for the placeholder. */
    val pictureAddress: String?,
    val updatedAt: Long,
    /** A play-through stopped part-way: Play continues there (FR-040). */
    val hasResumePlace: Boolean,
    /** Every visible entry is finished: only "Play from the beginning" is offered. */
    val allFinished: Boolean,
) {
    override fun toString(): String = "PlaylistSummary(entries=$entryCount)"
}

/** One visible entry, ready to show (data-model.md PlaylistEntry). */
data class PlaylistEntryInfo(
    val id: String,
    /** Stored position; pages continue after it. */
    val position: Long,
    val target: EntryTarget,
    val isFinished: Boolean,
    val playsAs: PlaysAs,
) {
    override fun toString(): String = "PlaylistEntryInfo(position=$position, playsAs=$playsAs)"
}

/** An entry's target with what its row shows. */
sealed interface EntryTarget {
    data class Item(
        val item: FeedItem,
    ) : EntryTarget {
        override fun toString(): String = "EntryTarget.Item"
    }

    data class Episode(
        val episode: app.metime.core.shows.Episode,
        val showTitle: String,
        /** The episode's own picture, else its show's. */
        val pictureAddress: String?,
    ) : EntryTarget {
        override fun toString(): String = "EntryTarget.Episode"
    }
}

/** A page of entries in order; [nextAfter] continues it, null at the end. */
data class PlaylistEntryPage(
    val entries: List<PlaylistEntryInfo>,
    val nextAfter: Long?,
)

/** A playlist in the add sheet (FR-010). */
data class PlaylistChoice(
    val id: String,
    val name: String,
    /** The target is already in it. */
    val contains: Boolean,
) {
    override fun toString(): String = "PlaylistChoice(contains=$contains)"
}

/** What a removal kept, for Undo (FR-031). Held in memory only. */
data class RemovedEntry(
    val entryId: String,
    val playlistId: String,
    val target: PlaylistTarget,
    val position: Long,
    val addedAt: Long,
)

sealed interface PlaylistCreateResult {
    data class Created(
        val playlistId: String,
        val name: String,
    ) : PlaylistCreateResult {
        override fun toString(): String = "Created"
    }

    data object NameEmpty : PlaylistCreateResult

    data object NameTooLong : PlaylistCreateResult

    data object NameTaken : PlaylistCreateResult

    /** createAndAdd only: the target can't be added (a show, or deleted). Nothing was created. */
    data object NotAddable : PlaylistCreateResult

    data class Failed(
        val reason: CaptureFailure,
    ) : PlaylistCreateResult
}

sealed interface PlaylistRenameResult {
    data object Renamed : PlaylistRenameResult

    data object NameEmpty : PlaylistRenameResult

    data object NameTooLong : PlaylistRenameResult

    data object NameTaken : PlaylistRenameResult

    data object NotFound : PlaylistRenameResult

    data class Failed(
        val reason: CaptureFailure,
    ) : PlaylistRenameResult
}

sealed interface PlaylistDeleteResult {
    data object Deleted : PlaylistDeleteResult

    data object NotFound : PlaylistDeleteResult

    data class Failed(
        val reason: CaptureFailure,
    ) : PlaylistDeleteResult
}

sealed interface PlaylistUndoResult {
    data object Restored : PlaylistUndoResult

    data object NotFound : PlaylistUndoResult

    /** A live playlist took the deleted one's name meanwhile (FR-001). */
    data object NameTaken : PlaylistUndoResult

    /** The playlist is at its limit again (FR-013). */
    data object Full : PlaylistUndoResult

    data class Failed(
        val reason: CaptureFailure,
    ) : PlaylistUndoResult
}

sealed interface PlaylistAddResult {
    data class Added(
        val name: String,
    ) : PlaylistAddResult {
        override fun toString(): String = "Added"
    }

    data class AlreadyThere(
        val name: String,
    ) : PlaylistAddResult {
        override fun toString(): String = "AlreadyThere"
    }

    data class Full(
        val limit: Int,
    ) : PlaylistAddResult

    /** The playlist is gone. */
    data object NotFound : PlaylistAddResult

    /** A show, or an item or episode that is gone (FR-014). */
    data object NotAddable : PlaylistAddResult

    data class Failed(
        val reason: CaptureFailure,
    ) : PlaylistAddResult
}

sealed interface PlaylistMoveResult {
    data object Moved : PlaylistMoveResult

    data object NotFound : PlaylistMoveResult

    data class Failed(
        val reason: CaptureFailure,
    ) : PlaylistMoveResult
}

sealed interface PlaylistRemoveResult {
    data class Removed(
        val token: RemovedEntry,
    ) : PlaylistRemoveResult

    data object NotFound : PlaylistRemoveResult

    data class Failed(
        val reason: CaptureFailure,
    ) : PlaylistRemoveResult
}

sealed interface PlaylistPlayResult {
    data object Started : PlaylistPlayResult

    /** No visible entries. */
    data object Empty : PlaylistPlayResult

    /** Every entry is finished: offer "Play from the beginning". */
    data object AllFinished : PlaylistPlayResult

    /** Entries remain but none can be opened. */
    data object NothingPlayable : PlaylistPlayResult

    data object NotFound : PlaylistPlayResult

    data class Failed(
        val reason: CaptureFailure,
    ) : PlaylistPlayResult
}

/** What the app does for the current entry (contracts/playlists-api.md "step"). */
sealed interface PlayStep {
    /** Play this episode with `Listening.play` and the app's player. */
    data class Listen(
        val episodeId: String,
    ) : PlayStep

    /** Open this item as from the Library (the embed viewer, or its source's app). */
    data class Watch(
        val itemId: String,
    ) : PlayStep

    /** Open this as from the Library (reader, post, browser, or its source's app) and wait for Next. */
    data class OpenAndWait(
        val target: PlaylistTarget,
    ) : PlayStep

    /** MeTime is in the background: show "Up next", paused, until it's in front again (R7). */
    data class WaitingInBackground(
        val target: PlaylistTarget,
        val title: String,
    ) : PlayStep {
        override fun toString(): String = "WaitingInBackground($target)"
    }

    /** The last entry is done: the bar closes, nothing else plays. */
    data object Ended : PlayStep
}

/** The live play-through (data-model.md PlayThrough). */
data class PlayThrough(
    val playlistId: String,
    val playlistName: String,
    val entryId: String?,
    /** 0-based place of the entry among the visible entries ("3 of 12" shows index + 1). */
    val index: Int,
    val count: Int,
    val fromBeginning: Boolean,
    val step: PlayStep,
    /** The entry went to its source's app: waiting for Next in MeTime (FR-041). */
    val handedOff: Boolean = false,
    /**
     * New for each start of a step, so the app starts it once, and again when the same entry is
     * started again (Play from here on the current one, Previous's restart of a video or page).
     */
    val startId: Long = 0,
) {
    override fun toString(): String = "PlayThrough(${index + 1} of $count, $step, handedOff=$handedOff)"
}
