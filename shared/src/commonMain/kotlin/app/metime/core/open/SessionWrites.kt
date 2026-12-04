package app.metime.core.open

import app.metime.core.feed.LibraryItems
import app.metime.core.library.model.ContentItem
import app.metime.core.library.model.EngagementEvent
import app.metime.core.library.model.EventType
import app.metime.core.library.model.ItemState
import app.metime.core.library.model.Validation
import app.metime.core.library.model.toDomain
import app.metime.core.library.model.toRow
import app.metime.core.lookup.Metadata
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.roundToLong

/**
 * What a [ViewingSession] writes, each run inside the session's transaction on the library
 * dispatcher and through `Validation` (invariant 4). Nothing is written for an item that's gone.
 */
internal class SessionWrites(
    private val opener: ItemOpener,
    private val itemId: String,
    private val sourceKey: String,
    /** Off for a source whose terms forbid listening statistics: no events at all. */
    private val keepsListeningRecord: Boolean = true,
) {
    private val items get() = opener.connection.database.contentItemQueries

    /** The live item, or null when it's gone (deleted while open). */
    fun liveItem(): ContentItem? =
        items
            .selectById(itemId)
            .executeAsOneOrNull()
            ?.toDomain()
            ?.takeIf { it.deletedAt == null }

    /** The player's place, within the length; an unplayed or finished video is in progress once it has one. */
    fun savePlace(
        seconds: Long,
        at: Long,
        mayRestart: Boolean,
        lengthConfirmed: Boolean,
    ) {
        val item = liveItem() ?: return
        // Without a known length it may be a live stream (seen only after two reports): keep no place.
        if (item.durationSeconds == null && !lengthConfirmed) return
        // A finished item stays finished unless it was played again since (a replay).
        if (item.state == ItemState.Finished && !mayRestart) return
        val place = item.durationSeconds?.let { minOf(seconds, it) } ?: seconds
        val state =
            when {
                item.state is ItemState.Unknown -> item.state
                place > 0 && item.state != ItemState.InProgress -> ItemState.InProgress
                else -> item.state
            }
        if (place == item.progressSeconds && state == item.state) return
        val now = opener.now()
        Validation.validate(item.copy(state = state, progressSeconds = place, updatedAt = now))
        items.setPlayback(state.raw, place, now, itemId)
        stamp(item, at, now)
    }

    /** The player's length replaces the saved one when different, and the place stays within it. */
    fun correctLength(
        duration: Double,
        at: Long,
    ) {
        val item = liveItem() ?: return
        val length = duration.roundToLong()
        if (length < 1 || length == item.durationSeconds) return
        val now = opener.now()
        val place = minOf(item.progressSeconds, length)
        Validation.validate(item.copy(durationSeconds = length, progressSeconds = place, updatedAt = now))
        if (place != item.progressSeconds) items.setPlayback(item.state.raw, place, now, itemId)
        items.setDuration(length, now, itemId)
        stamp(item, at, now)
    }

    /** Played to the end: finished, with a "finished" event (FR-023). */
    fun finish(at: Long) {
        val item = liveItem() ?: return
        if (item.state is ItemState.Unknown) return
        val now = opener.now()
        val place = item.durationSeconds ?: item.progressSeconds
        Validation.validate(item.copy(state = ItemState.Finished, progressSeconds = place, updatedAt = now))
        items.setPlayback(ItemState.Finished.raw, place, now, itemId)
        event(EventType.Finished, at, null)
        stamp(item, at, now)
    }

    /** "Mark as finished" from the viewer: finished with a "finished" event, like the card menu (FR-041). */
    fun markFinished(at: Long): app.metime.core.feed.ChangeResult {
        val item = liveItem() ?: return app.metime.core.feed.ChangeResult.NotFound
        if (item.state != ItemState.Unplayed && item.state != ItemState.InProgress) {
            return app.metime.core.feed.ChangeResult.Unchanged
        }
        val now = opener.now()
        Validation.validate(item.copy(state = ItemState.Finished, updatedAt = now))
        items.setState(ItemState.Finished.raw, now, itemId)
        event(EventType.Finished, at, null)
        return app.metime.core.feed.ChangeResult.Changed
    }

    /** FR-042: an unplayed page or post on screen long enough is in progress. */
    fun startIfEngaged(visibleMillis: Long) {
        if (visibleMillis < LibraryItems.ENGAGED_SECONDS * MILLIS) return
        val item = liveItem() ?: return
        if (item.state != ItemState.Unplayed) return
        val now = opener.now()
        Validation.validate(item.copy(state = ItemState.InProgress, updatedAt = now))
        items.setState(ItemState.InProgress.raw, now, itemId)
    }

    /** Time on screen, estimated, when at least [MIN_TIME_SPENT_SECONDS] (FR-004, research R11). */
    fun recordTimeSpent(
        visibleMillis: Long,
        at: Long,
    ) {
        val seconds = visibleMillis / MILLIS
        if (seconds >= MIN_TIME_SPENT_SECONDS) event(EventType.TimeSpent, at, seconds)
    }

    private fun event(
        type: EventType,
        at: Long,
        seconds: Long?,
    ) {
        if (!keepsListeningRecord) return
        opener.connection.database.engagementEventQueries.insert(
            Validation
                .validate(
                    EngagementEvent(Validation.newId(), itemId, type, at, seconds, type == EventType.TimeSpent, at),
                ).toRow(),
        )
    }

    /** Records when the player last reported, so what it reported expires after 30 days (research R11). */
    private fun stamp(
        item: ContentItem,
        at: Long,
        now: Long,
    ) {
        val metadata =
            Metadata.with(
                item.metadata,
                mapOf(
                    "$sourceKey.${ViewingSession.PLAYER_DATA_AT}" to JsonPrimitive(at),
                ),
            )
        Validation.validate(item.copy(metadata = metadata, updatedAt = now))
        items.setMetadata(metadata, now, itemId)
    }

    private companion object {
        const val MILLIS = 1_000L
        const val MIN_TIME_SPENT_SECONDS = 2L
    }
}
