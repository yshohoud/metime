package app.metime.core.open

import app.metime.core.library.LibraryConnection
import app.metime.core.library.model.Validation
import app.metime.core.library.model.ValidationException
import app.metime.core.library.model.toDomain
import app.metime.core.logging.coreLog
import app.metime.core.lookup.Metadata
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * What a source's player reported (an item's place and length) is kept at most [MAX_AGE_MILLIS]
 * after it last reported them (research R11, YouTube Developer Policies III.E.4.d): then both are
 * cleared and the item keeps its state. Runs once each time the library opens.
 */
internal object PlayerDataExpiry {
    const val MAX_AGE_MILLIS = 30L * 24 * 60 * 60 * 1_000

    /** Clears expired player data and returns how many items it cleared. */
    fun run(
        connection: LibraryConnection,
        now: Long,
    ): Int {
        val queries = connection.database.contentItemQueries
        var cleared = 0
        connection.database.transaction {
            for (row in queries.withPlayerData().executeAsList()) {
                try {
                    if (clearIfExpired(connection, row.id, row.metadata, now)) cleared++
                } catch (e: ValidationException) {
                    // A row that breaks a newer rule is left as it is: it mustn't stop the app starting,
                    // nor the other rows' expiry (review). Only the field is logged (Constitution X).
                    coreLog.w { "Player data not cleared for one item: invalid ${e.field}" }
                }
            }
        }
        return cleared
    }

    private fun clearIfExpired(
        connection: LibraryConnection,
        id: String,
        rawMetadata: String,
        now: Long,
    ): Boolean {
        val queries = connection.database.contentItemQueries
        val metadata = Metadata.read(rawMetadata)
        val stamps = metadata.keys.filter { it.endsWith(".${ViewingSession.PLAYER_DATA_AT}") }
        val latest = stamps.mapNotNull { (metadata[it] as? JsonPrimitive)?.longOrNull }.maxOrNull()
        val item = queries.selectById(id).executeAsOneOrNull()?.toDomain()
        if (latest == null || now - latest <= MAX_AGE_MILLIS || item == null) return false
        val kept = JsonObject(metadata.filterKeys { it !in stamps }).toString()
        Validation.validate(item.copy(progressSeconds = 0, durationSeconds = null, metadata = kept, updatedAt = now))
        queries.clearPlayerData(kept, now, id)
        return true
    }
}
