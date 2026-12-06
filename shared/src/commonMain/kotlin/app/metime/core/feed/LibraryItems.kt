package app.metime.core.feed

import app.metime.core.capture.CaptureFailure
import app.metime.core.capture.LinkNormalizer
import app.metime.core.capture.SourceRecognizer
import app.metime.core.library.LibraryConnection
import app.metime.core.library.model.ContentItem
import app.metime.core.library.model.DetailsLookup
import app.metime.core.library.model.EngagementEvent
import app.metime.core.library.model.EnrichmentStatus
import app.metime.core.library.model.EventType
import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.ItemState
import app.metime.core.library.model.LookupPurpose
import app.metime.core.library.model.Validation
import app.metime.core.library.model.toDomain
import app.metime.core.library.model.toRow
import app.metime.core.logging.coreLog
import app.metime.core.lookup.Metadata
import app.metime.core.platform.Clock
import app.metime.core.platform.CredentialStore
import app.metime.core.platform.CredentialStoreUnavailable
import app.metime.core.platform.UnavailableCredentialStore
import app.metime.core.shows.ShowsRepository
import app.metime.core.shows.StoredCredentials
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

/** What marking an item finished or not finished did (feature 004 FR-040, contracts/open-api.md). */
sealed interface ChangeResult {
    data object Changed : ChangeResult

    /** Already in that state, or a state from a newer version that this one leaves alone. */
    data object Unchanged : ChangeResult

    data object NotFound : ChangeResult

    data class Failed(
        val reason: CaptureFailure,
    ) : ChangeResult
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
    /** Shows' sign-ins: removed on delete and held here for Undo (feature 005 research R5). */
    private val credentials: CredentialStore = UnavailableCredentialStore,
) {
    /**
     * Deleted shows' credentials until Undo; lost if the app closes, and the restored show then asks
     * for a sign-in (the safe side). Touched only on the library dispatcher.
     */
    private val heldCredentials = HashMap<String, StoredCredentials>()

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
                        // Items added here (tests, previews) are matched by their address as given.
                        identityKey = item.url,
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
            }.also { if (it == DeleteResult.Deleted) holdCredentials(itemId) }
        }

    private fun holdCredentials(itemId: String) {
        try {
            credentials.get(itemId)?.let { heldCredentials[itemId] = it }
            credentials.remove(itemId)
        } catch (e: CredentialStoreUnavailable) {
            coreLog.w { "Credentials not held: ${e::class.simpleName}" }
        }
    }

    /** Undo: the held credentials go back; none held (app closed, store locked) means signing in again. */
    private fun restoreCredentials(itemId: String) {
        val show =
            connection.database.feedShowQueries
                .selectById(itemId)
                .executeAsOneOrNull() ?: return
        if (show.has_credentials == 0L) return
        val held = heldCredentials.remove(itemId)
        val restored =
            held != null &&
                try {
                    credentials.put(itemId, held.host, held.credentials)
                    true
                } catch (e: CredentialStoreUnavailable) {
                    coreLog.w { "Credentials not restored: ${e::class.simpleName}" }
                    false
                }
        if (!restored) {
            ShowsRepository(
                connection,
            ).setSignIn(itemId, needsSignIn = true, hasCredentials = false, now = clock.now().toEpochMilliseconds())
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
            }.also { if (it == UndoResult.Restored) restoreCredentials(itemId) }
        }

    /**
     * Marks the item finished and records a "finished" event (feature 004 FR-040, FR-041). An item
     * already finished, or in a state from a newer version, is left as it is.
     */
    @Throws(Exception::class)
    suspend fun markFinished(itemId: String): ChangeResult =
        changeState(itemId) { item, now ->
            if (item.state != ItemState.Unplayed && item.state != ItemState.InProgress) return@changeState null
            // None for a source whose terms forbid listening statistics (Spotify Developer Policy III.13).
            if (app.metime.core.open.sources.SourceProfiles
                    .forSource(item.source)
                    .keepsListeningRecord
            ) {
                connection.database.engagementEventQueries.insert(
                    Validation
                        .validate(
                            EngagementEvent(Validation.newId(), item.id, EventType.Finished, now, null, false, now),
                        ).toRow(),
                )
            }
            ItemState.Finished
        }

    /**
     * Puts a finished item back (FR-040): in progress when it has progress or was read for at least
     * [ENGAGED_SECONDS] in one opening, otherwise unplayed. Records nothing; the earlier "finished"
     * event stays (history is edited in Insights, Constitution VI).
     */
    @Throws(Exception::class)
    suspend fun markNotFinished(itemId: String): ChangeResult =
        changeState(itemId) { item, _ ->
            if (item.state != ItemState.Finished) return@changeState null
            val engaged =
                item.progressSeconds > 0 ||
                    connection.database.engagementEventQueries
                        .hasTimeSpentAtLeast(item.id, ENGAGED_SECONDS)
                        .executeAsOne()
            if (engaged) ItemState.InProgress else ItemState.Unplayed
        }

    /** Runs [decide] on the live item in one transaction; a non-null state it returns is written. */
    private suspend fun changeState(
        itemId: String,
        decide: (ContentItem, Long) -> ItemState?,
    ): ChangeResult =
        withContext(dispatcher) {
            write<ChangeResult>({ ChangeResult.Failed(it) }) {
                val db = connection.database
                db.transactionWithResult<ChangeResult> {
                    val item =
                        db.contentItemQueries
                            .selectById(itemId)
                            .executeAsOneOrNull()
                            ?.toDomain()
                    if (item == null || item.deletedAt != null) return@transactionWithResult ChangeResult.NotFound
                    val now = clock.now().toEpochMilliseconds()
                    val state = decide(item, now) ?: return@transactionWithResult ChangeResult.Unchanged
                    Validation.validate(item.copy(state = state, updatedAt = now)) // Invariant 4.
                    db.contentItemQueries.setState(state.raw, now, item.id)
                    ChangeResult.Changed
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
        // A show keeps its "show:" key or gets one of its own: never a link's (stage 1 review).
        if (item.kind == ItemKind.Show) return learned ?: "item:${item.id}"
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

    private inline fun <T> write(
        failed: (CaptureFailure) -> T,
        block: () -> T,
    ): T = storageWrite(isCorruption, failed, block)

    internal companion object {
        /** Reading for this long in one opening counts as started (feature 004 FR-040, FR-042). */
        const val ENGAGED_SECONDS = 10L
    }
}
