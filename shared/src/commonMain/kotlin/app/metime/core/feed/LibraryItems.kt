package app.metime.core.feed

import app.metime.core.capture.CaptureFailure
import app.metime.core.capture.LinkNormalizer
import app.metime.core.capture.SourceRecognizer
import app.metime.core.library.LibraryConnection
import app.metime.core.library.model.ContentItem
import app.metime.core.library.model.DetailsLookup
import app.metime.core.library.model.EnrichmentStatus
import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.LookupPurpose
import app.metime.core.library.model.Validation
import app.metime.core.library.model.ValidationException
import app.metime.core.library.model.toDomain
import app.metime.core.library.model.toRow
import app.metime.core.logging.coreLog
import app.metime.core.lookup.Metadata
import app.metime.core.platform.Clock
import app.metime.core.platform.isSqliteBusy
import app.metime.core.platform.isStorageFailure
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/** What's known about an item when it's added. */
data class NewItem(
    val kind: ItemKind,
    val source: String,
    val url: String,
    val title: String,
    val thumbnailUrl: String?,
    val durationSeconds: Long?,
)

/** What deleting an item did (FR-028, contracts/capture-api.md). */
sealed interface DeleteResult {
    data object Deleted : DeleteResult

    data object NotFound : DeleteResult

    data class Failed(
        val reason: CaptureFailure,
    ) : DeleteResult
}

/** What undoing a delete did (FR-029). */
sealed interface UndoResult {
    data object Restored : UndoResult

    data object NotFound : UndoResult

    data class Failed(
        val reason: CaptureFailure,
    ) : UndoResult
}

/**
 * Adds and deletes library items. Every item is validated first (data-model.md rules). Deleting
 * only marks the item (feature 003 research.md R10): it disappears from the Library, the export's
 * items and counts at once, and stays complete, with its history, for Insights.
 */
class LibraryItems internal constructor(
    private val connection: LibraryConnection,
    private val dispatcher: CoroutineDispatcher,
    private val clock: Clock,
    /** The platform's check for a damaged library, so a delete on a damaged page is a failure the UI shows. */
    private val isCorruption: (Throwable) -> Boolean = { false },
) {
    /** Saves [item] now and returns its id. Throws a ValidationException for invalid items. */
    @Throws(Exception::class)
    suspend fun add(item: NewItem): String =
        withContext(dispatcher) {
            val now = clock.now().toEpochMilliseconds()
            val row =
                Validation.validate(
                    ContentItem(
                        id = Validation.newId(),
                        kind = item.kind,
                        source = item.source,
                        url = item.url,
                        localRef = null,
                        title = item.title,
                        thumbnailUrl = item.thumbnailUrl,
                        durationSeconds = item.durationSeconds,
                        enrichmentStatus = EnrichmentStatus.Done,
                        savedAt = now,
                        createdAt = now,
                        updatedAt = now,
                    ),
                )
            connection.database.contentItemQueries
                .insert(row.toRow())
            row.id
        }

    /**
     * Marks the item as deleted and cancels its pending lookup, in one transaction (FR-028,
     * FR-030). Notes, playlist places, history, details and its kept picture all stay.
     */
    @Throws(Exception::class)
    suspend fun delete(itemId: String): DeleteResult =
        withContext(dispatcher) {
            write<DeleteResult>({ DeleteResult.Failed(it) }) {
                val db = connection.database
                db.transactionWithResult<DeleteResult> {
                    val now = clock.now().toEpochMilliseconds()
                    val item = db.contentItemQueries.selectById(itemId).executeAsOneOrNull()
                    if (item == null || item.deleted_at != null) return@transactionWithResult DeleteResult.NotFound
                    Validation.validate(item.toDomain().copy(deletedAt = now, updatedAt = now)) // Invariant 4.
                    db.contentItemQueries.markDeleted(deletedAt = now, updatedAt = now, id = itemId)
                    db.detailsLookupQueries.removeForItem(itemId)
                    DeleteResult.Deleted
                }
            }
        }

    /**
     * Brings a deleted item back exactly as it was (FR-029); a lookup it was still waiting for is
     * queued again, due now. Its identity is recomputed, so a later share in another form finds it;
     * if the link was saved again meanwhile, the restored item gets an identity of its own (both
     * stay, never merged).
     */
    @Throws(Exception::class)
    suspend fun undoDelete(itemId: String): UndoResult =
        withContext(dispatcher) {
            write<UndoResult>({ UndoResult.Failed(it) }) {
                val db = connection.database
                db.transactionWithResult<UndoResult> {
                    val item =
                        db.contentItemQueries
                            .selectById(itemId)
                            .executeAsOneOrNull()
                            ?.toDomain() ?: return@transactionWithResult UndoResult.NotFound
                    if (item.deletedAt == null) return@transactionWithResult UndoResult.Restored
                    val now = clock.now().toEpochMilliseconds()
                    val identity = restoredIdentity(item)
                    Validation.validate(item.copy(deletedAt = null, identityKey = identity, updatedAt = now))
                    db.contentItemQueries.restoreDeleted(identityKey = identity, updatedAt = now, id = itemId)
                    requeueLookups(item, now)
                    UndoResult.Restored
                }
            }
        }

    /**
     * The identity a restored item takes: the one it had when no live item has taken it (it may have
     * been learned from a lookup, research.md R5), else the one its link gives now, else one of its
     * own when the link was saved again meanwhile (both stay, never merged; batch 8 review).
     */
    private fun restoredIdentity(item: ContentItem): String? {
        val url = item.url ?: return item.identityKey
        val queries = connection.database.contentItemQueries
        val free = { key: String -> queries.liveIdByIdentity(key).executeAsOneOrNull() == null }
        val recognised = SourceRecognizer.recognize(LinkNormalizer.normalize(url)).identityKey
        val learned = item.identityKey?.takeIf { it != url && free(it) }
        return learned ?: recognised.takeIf(free) ?: "item:${item.id}"
    }

    /** The lookups the item was still waiting for when it was deleted, due now. */
    private fun requeueLookups(
        item: ContentItem,
        now: Long,
    ) {
        val queries = connection.database.detailsLookupQueries
        val purposes =
            listOfNotNull(
                LookupPurpose.Details.takeIf { item.enrichmentStatus == EnrichmentStatus.Pending },
                LookupPurpose.KeepPicture.takeIf {
                    item.thumbnailUrl != null &&
                        !Metadata.isPictureKept(
                            item.metadata,
                        )
                },
            )
        for (purpose in purposes) {
            queries.insertIfAbsent(Validation.validate(DetailsLookup(item.id, purpose, 0, now, null, now, now)).toRow())
        }
    }

    /** Runs [block]; a full disk or busy or damaged library is a failure the UI shows, never a crash (FR-031). */
    @Suppress("TooGenericExceptionCaught") // Only the named conditions are handled; the rest propagate.
    private inline fun <T> write(
        failed: (CaptureFailure) -> T,
        block: () -> T,
    ): T =
        try {
            block()
        } catch (e: ValidationException) {
            // An older row breaking a newer rule elsewhere: the change isn't made, and the UI says so.
            coreLog.w { "An item couldn't be changed: ${e.field} fails validation" }
            failed(CaptureFailure.STORAGE_ERROR)
        } catch (e: Exception) {
            if (!e.isStorageFailure() && !e.isSqliteBusy() && !isCorruption(e)) throw e
            coreLog.w { "An item couldn't be changed (${e::class.simpleName})" }
            val full =
                listOf("SQLITE_FULL", "disk is full", "No space left").any {
                    e.message.orEmpty().contains(it, ignoreCase = true)
                }
            failed(if (full) CaptureFailure.OUT_OF_SPACE else CaptureFailure.STORAGE_ERROR)
        }
}
