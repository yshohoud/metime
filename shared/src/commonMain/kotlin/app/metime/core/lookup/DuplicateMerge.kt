package app.metime.core.lookup

import app.metime.core.capture.SharedText
import app.metime.core.library.model.ContentItem
import app.metime.core.library.model.EnrichmentStatus
import app.metime.core.library.model.ItemState
import app.metime.core.library.model.Validation
import app.metime.core.library.model.toRow
import app.metime.core.logging.coreLog
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okio.IOException

/**
 * A short link that turns out to be an item already saved (research.md R5, SC-003): the two become
 * one. The older item is kept; everything the other had comes with it: history, notes, playlist
 * places, shared text, the later save time, playback (the further along), details the kept one is
 * still missing, and its kept picture. Only then is the other row removed, so nothing is lost
 * (Constitution I, invariant 6). The rows change in one transaction; files after it commits.
 */
internal class DuplicateMerge(
    private val store: LookupStore,
    private val pictures: KeptPictures,
) {
    private class Merge(
        val kept: ContentItem,
        val mergedId: String,
        val movePicture: Boolean,
    )

    /**
     * The item to continue the lookup with: [item] itself (re-read) when it was kept, null when it
     * was merged into an older item and its lookup has nothing left to do. Without a duplicate,
     * [item] unchanged.
     */
    fun afterMerge(
        item: ContentItem,
        result: LookupResult,
    ): ContentItem? {
        val resolved = (result as? LookupResult.Found)?.details?.resolvedIdentityKey ?: return item
        val merge = store.transaction { mergeIfDuplicate(item, resolved) } ?: return item
        // Files once the rows are committed: a failed commit leaves both items and their pictures.
        try {
            if (merge.movePicture) pictures.move(merge.mergedId, merge.kept.id) else pictures.remove(merge.mergedId)
        } catch (e: IOException) {
            // The merge stands; a missing file is fetched and kept again when the card shows (FR-015b).
            coreLog.w { "A merged item's picture couldn't be moved (${e::class.simpleName})" }
        }
        return merge.kept.takeIf { it.id == item.id }
    }

    private fun mergeIfDuplicate(
        item: ContentItem,
        resolved: String,
    ): Merge? {
        val key = store.adoptableIdentity(item, resolved) ?: return null
        val other = store.liveIdWithIdentity(key)?.takeIf { it != item.id }?.let(store::item) ?: return null
        val older = other.createdAt < item.createdAt || (other.createdAt == item.createdAt && other.id < item.id)
        val (kept, merged) = if (older) other to item else item to other
        val db = store.library.database
        db.engagementEventQueries.moveToItem(toItem = kept.id, fromItem = merged.id)
        db.noteQueries.moveToItem(toItem = kept.id, fromItem = merged.id)
        db.playlistQueries.moveEntriesToItem(toItem = kept.id, fromItem = merged.id)
        val movePicture = !store.isPictureKept(kept) && store.isPictureKept(merged)
        val combined = Validation.validate(combine(kept, merged, movePicture))
        val row = combined.toRow()
        db.contentItemQueries.updateDetails(
            kind = row.kind,
            title = row.title,
            thumbnailUrl = row.thumbnail_url,
            durationSeconds = row.duration_seconds,
            metadata = row.metadata,
            enrichmentStatus = row.enrichment_status,
            identityKey = row.identity_key,
            visibility = row.visibility,
            embeddable = row.embeddable,
            updatedAt = row.updated_at,
            id = row.id,
        )
        db.contentItemQueries.setPlayback(row.state, row.progress_seconds, row.updated_at, row.id)
        db.contentItemQueries.bumpSaved(row.saved_at, row.shared_text, row.updated_at, row.id)
        // Its lookups go with it (cascade).
        db.contentItemQueries.deleteById(merged.id)
        return Merge(store.item(kept.id) ?: combined, merged.id, movePicture)
    }

    /** [kept] with what [merged] adds. */
    private fun combine(
        kept: ContentItem,
        merged: ContentItem,
        movePicture: Boolean,
    ): ContentItem {
        // The merged item's details are the real ones when the kept item has none yet.
        val details = merged.enrichmentStatus == EnrichmentStatus.Done && kept.enrichmentStatus != EnrichmentStatus.Done
        val base = if (details) merged else kept
        val duration = maxOfNullable(kept.durationSeconds, merged.durationSeconds)
        val metadata =
            JsonObject(
                Metadata.read(merged.metadata) + Metadata.read(kept.metadata) +
                    (if (movePicture) mapOf("picture_kept" to JsonPrimitive(true)) else emptyMap()),
            ).toString()
        return kept.copy(
            kind = base.kind,
            title = base.title,
            thumbnailUrl = kept.thumbnailUrl ?: merged.thumbnailUrl,
            durationSeconds = duration,
            enrichmentStatus = if (details) EnrichmentStatus.Done else kept.enrichmentStatus,
            metadata = metadata,
            state = furtherAlong(kept.state, merged.state),
            progressSeconds = maxOf(kept.progressSeconds, merged.progressSeconds),
            savedAt = maxOf(kept.savedAt, merged.savedAt),
            sharedText = SharedText.merge(kept.sharedText, merged.sharedText),
            sharedFromApp = kept.sharedFromApp ?: merged.sharedFromApp,
            sharedFromBasis = kept.sharedFromBasis ?: merged.sharedFromBasis,
            visibility = kept.visibility ?: merged.visibility,
            embeddable = kept.embeddable ?: merged.embeddable,
            updatedAt = store.now(),
        )
    }

    private fun maxOfNullable(
        a: Long?,
        b: Long?,
    ): Long? = if (a == null || b == null) a ?: b else maxOf(a, b)

    /** Finished beats in progress beats unplayed; a state from a newer version is kept as it is. */
    private fun furtherAlong(
        a: ItemState,
        b: ItemState,
    ): ItemState {
        val order = listOf(ItemState.Unplayed, ItemState.InProgress, ItemState.Finished)
        val (ia, ib) = order.indexOf(a) to order.indexOf(b)
        return if (ia < 0 || ib < 0 || ia >= ib) a else b
    }
}
