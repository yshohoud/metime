package app.metime.core.shows

import app.metime.core.library.LibraryConnection
import app.metime.core.library.model.EngagementEvent
import app.metime.core.library.model.EventType
import app.metime.core.library.model.Validation
import app.metime.core.library.model.toRow

/** Records an event about an episode under its show's item (data-model.md engagement_event.episode_id). */
internal fun LibraryConnection.episodeEvent(
    showId: String,
    episodeId: String,
    type: EventType,
    at: Long,
    seconds: Long? = null,
    estimated: Boolean = false,
) {
    val event =
        EngagementEvent(
            id = Validation.newId(),
            itemId = showId,
            type = type,
            occurredAt = at,
            durationSeconds = seconds,
            // MeTime's own player measures listening (research R8); time in the reader is estimated.
            isEstimated = estimated,
            createdAt = at,
            episodeId = episodeId,
        )
    database.engagementEventQueries.insert(Validation.validate(event).toRow())
}
