package app.metime.core.library.model

import app.metime.db.Details_lookup

/** Conversions for details_lookup rows (feature 003). */
fun Details_lookup.toDomain(): DetailsLookup =
    DetailsLookup(item_id, LookupPurpose.from(purpose), attempts, next_attempt_at, last_outcome, created_at, updated_at)

fun DetailsLookup.toRow(): Details_lookup =
    Details_lookup(itemId, purpose.raw, attempts, nextAttemptAt, lastOutcome, createdAt, updatedAt)
