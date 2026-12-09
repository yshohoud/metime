package app.metime.core.capture

import app.metime.core.library.LibraryConnection
import app.metime.core.library.model.ContentItem
import app.metime.core.library.model.DetailsLookup
import app.metime.core.library.model.EngagementEvent
import app.metime.core.library.model.EnrichmentStatus
import app.metime.core.library.model.EventType
import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.LookupPurpose
import app.metime.core.library.model.Validation
import app.metime.core.library.model.ValidationException
import app.metime.core.library.model.toDomain
import app.metime.core.library.model.toRow
import app.metime.core.logging.coreLog
import app.metime.core.lookup.DetailsLookupService
import app.metime.core.lookup.Metadata
import app.metime.core.platform.PlatformServices
import app.metime.core.platform.isSqliteBusy
import app.metime.core.platform.isStorageFailure
import app.metime.core.shows.AppleLookup
import app.metime.core.shows.ShowsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okio.IOException

/** What [CaptureService.drainInbox] did. */
data class DrainReport(
    val applied: Int,
    val alreadySaved: Int,
    val waiting: Int,
    val quarantined: Int,
)

/**
 * Saves shares (research.md R1, contracts/capture-api.md): every share is written to the inbox
 * first, then applied to the library in one transaction (item, `saved` event and queued lookup).
 * Nothing here uses the network (FR-005).
 */
@Suppress("TooManyFunctions") // The share entry point's whole contract; the playlist part is in SharePlaylists.
class CaptureService internal constructor(
    private val platform: PlatformServices,
    private val dispatcher: CoroutineDispatcher,
    private val connection: () -> LibraryConnection?,
    private val lookups: DetailsLookupService,
) {
    val inbox = CaptureInbox(platform)

    /**
     * Feature 006 (research R8): the inbox entry of the last share that came back [CaptureOutcome.Queued],
     * so its confirmation can still add it to playlists through [choosePlaylists].
     */
    @kotlin.concurrent.Volatile
    var lastQueuedEntryId: String? = null
        private set

    private val sharePlaylists = SharePlaylists(platform)

    /** Applies keep running after [capture] stops waiting for them, so a slow save still finishes. */
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    /**
     * Saves [payload]: durable in the inbox first, then applied within [deadlineMillis]. Expected
     * failures are outcomes, never exceptions (Constitution XI).
     */
    @Throws(Exception::class)
    suspend fun capture(
        payload: SharePayload,
        deadlineMillis: Long = DEFAULT_DEADLINE_MILLIS,
    ): CaptureOutcome {
        val link =
            when (val parsed = ShareParser.parse(payload)) {
                ShareParse.NoLink -> return CaptureOutcome.NoLink
                is ShareParse.Unsupported -> return CaptureOutcome.UnsupportedLink(parsed.reason)
                is ShareParse.Link -> parsed.link
            }
        val entry =
            try {
                // The link is kept apart from the text, so however the text is shortened the link stays
                // exactly as shared (re-review M4).
                // Off the caller's thread (the share UI's main thread), batch 3 review M7.
                withContext(Dispatchers.IO) { inbox.write(payload.copy(url = link.url, text = link.sharedText)) }
            } catch (e: IOException) {
                coreLog.w { "A share couldn't be written to the inbox (${e::class.simpleName})" }
                val full = platform.freeSpace.freeBytes(platform.locations.root) < MIN_FREE_BYTES
                return CaptureOutcome.Failed(if (full) CaptureFailure.OUT_OF_SPACE else CaptureFailure.STORAGE_ERROR)
            }
        val save = scope.async { apply(entry) }
        // Waited for on real time (not the caller's), so the confirmation comes within the budget.
        val outcome = withContext(Dispatchers.Default) { withTimeoutOrNull(deadlineMillis) { save.await() } }
        if (outcome == null) {
            save.invokeOnCompletion { error ->
                if (error != null && error !is CancellationException) {
                    coreLog.e { "A queued share failed to apply (${error::class.simpleName}); it stays in the inbox" }
                }
            }
        }
        val result = outcome ?: CaptureOutcome.Queued
        lastQueuedEntryId = entry.id.takeIf { result == CaptureOutcome.Queued }
        return result
    }

    /**
     * Feature 006 (Story 3, research R8): adds the share in inbox entry [entryId] to [playlistIds]. A
     * share still waiting records the choice, applied with it; one applied meanwhile is added now.
     * False when the share is unknown (applied long ago, or never queued).
     */
    @Throws(Exception::class)
    suspend fun choosePlaylists(
        entryId: String,
        playlistIds: List<String>,
    ): Boolean =
        withContext(dispatcher) {
            inbox.choosePlaylists(entryId, playlistIds) ||
                connection()?.let { sharePlaylists.addLate(it, entryId, playlistIds) } == true
        }

    /** Waits for every apply [capture] stopped waiting for (the extension, before it lets go of the library). */
    internal suspend fun awaitPending() {
        scope.coroutineContext[Job]
            ?.children
            ?.toList()
            .orEmpty()
            .forEach { it.join() }
    }

    /** The last item saved by sharing, summed up for the debug menus (T084); null when there's none. */
    @Throws(Exception::class)
    suspend fun lastCapture(): LastCapture? =
        withContext(dispatcher) {
            connection()
                ?.database
                ?.contentItemQueries
                ?.lastShared()
                ?.executeAsOneOrNull()
                ?.let {
                    LastCapture(
                        source = it.source,
                        kind = it.kind,
                        sharingApp = it.shared_from_app,
                        basis = it.shared_from_basis,
                        pictureStep = Metadata.pictureStep(it.metadata),
                    )
                }
        }

    /** Applies every waiting share, oldest first (at startup, wake-up and after another process wrote). */
    @Throws(Exception::class)
    suspend fun drainInbox(): DrainReport = withContext(dispatcher) { drainNow() }

    /** [drainInbox] for code already on the library thread (startup). */
    internal fun drainNow(): DrainReport {
        var applied = 0
        var already = 0
        var waiting = 0
        val quarantinedBefore = inbox.quarantinedCount
        for (entry in inbox.pending()) {
            when (applyOrQuarantine(entry)) {
                is CaptureOutcome.Saved -> applied++
                is CaptureOutcome.AlreadySaved -> already++
                CaptureOutcome.Queued -> waiting++
                else -> Unit
            }
        }
        return DrainReport(applied, already, waiting, inbox.quarantinedCount - quarantinedBefore)
    }

    /**
     * Applies one waiting entry during a drain. One that's broken (it can't be read as a valid item)
     * is set aside at once; one that fails for an unexpected reason is retried at later drains and
     * set aside after [MAX_APPLY_FAILURES], so one bad share can never stop the app from starting
     * (invariant 6: kept and counted, see [setAsideCount]; review H1).
     */
    @Suppress("TooGenericExceptionCaught") // Logged by type; the entry is kept either way.
    private fun applyOrQuarantine(entry: CaptureInbox.Entry): CaptureOutcome? =
        try {
            apply(entry)
        } catch (e: ValidationException) {
            coreLog.e { "A waiting share isn't a valid item (${e.field}); kept aside" }
            inbox.quarantine(entry.id)
            null
        } catch (e: Exception) {
            val failures = inbox.recordFailure(entry)
            coreLog.e { "A waiting share couldn't be applied (${e::class.simpleName}, failure $failures)" }
            if (failures >= MAX_APPLY_FAILURES) {
                inbox.quarantine(entry.id)
                null
            } else {
                CaptureOutcome.Queued
            }
        }

    /** Shares set aside because they couldn't be applied, so the app can tell the user (invariant 6). */
    fun setAsideCount(): Int = inbox.setAsideCount()

    /**
     * Shares set aside since the user was last told (T076a, invariant 6): the Library shows a notice
     * while this is above zero. The entries stay in `quarantine/inbox/` for export or support.
     */
    @Throws(Exception::class)
    suspend fun unseenSetAside(): Int =
        withContext(Dispatchers.IO) { (inbox.setAsideCount() - inbox.acknowledgedSetAside()).coerceAtLeast(0) }

    /** The user has seen the notice for [seen] shares (the number it showed): not shown again for those. */
    @Throws(Exception::class)
    suspend fun acknowledgeSetAside(seen: Int) = withContext(Dispatchers.IO) { inbox.acknowledgeSetAside(seen) }

    /**
     * Applies one inbox entry in a single transaction, then deletes it. Must run on the library
     * thread. A library that's closed, full or damaged leaves the entry waiting ([CaptureOutcome.Queued]).
     */
    @Suppress("TooGenericExceptionCaught") // Only storage failures and corruption are handled; the rest is rethrown.
    internal fun apply(entry: CaptureInbox.Entry): CaptureOutcome {
        val library = connection() ?: return CaptureOutcome.Queued
        // The link worked out when sharing is authoritative: parsing again could reject a link whose
        // characters came from unwrapping, or pick another link from the text (T108 review).
        val stored = entry.url?.takeIf(Validation::isAllowedUrl)
        val link =
            when (
                val parsed =
                    if (stored !=
                        null
                    ) {
                        ShareParse.Link(ShareParser.stored(stored, entry.text, entry.payload().subject))
                    } else {
                        ShareParser.parse(entry.payload())
                    }
            ) {
                is ShareParse.Link -> parsed.link
                else -> {
                    // Can't happen for entries this version wrote; a newer one's is kept, not dropped.
                    inbox.quarantine(entry.id)
                    return CaptureOutcome.NoLink
                }
            }
        val outcome =
            try {
                save(library, entry, link)
            } catch (e: Exception) {
                val retryable =
                    e.isStorageFailure() ||
                        e.isSqliteBusy() ||
                        platform.databaseDrivers.isCorruption(e) ||
                        // Another process saved the same link meanwhile: next time it's found and bumped.
                        platform.databaseDrivers.isConstraintViolation(e)
                if (!retryable) throw e
                coreLog.w { "A share couldn't be saved yet (${e::class.simpleName}); it waits in the inbox" }
                return CaptureOutcome.Queued
            }
        // The share is saved: its entry goes first, so the optional picture can't change that outcome
        // or set a saved share aside (T108 review).
        val preview = if (outcome is CaptureOutcome.Saved) previewOf(entry) else null
        sharePlaylists.applied(library, entry, outcome)
        inbox.remove(entry.id)
        if (outcome is CaptureOutcome.Saved && preview != null) keepSharedPicture(library, outcome.itemId, preview)
        return outcome
    }

    /** The sharing app's preview picture, read before its entry is removed; null if it can't be read. */
    private fun previewOf(entry: CaptureInbox.Entry): ByteArray? =
        try {
            inbox.previewImage(entry)
        } catch (e: IOException) {
            coreLog.w {
                "The sharing app's picture couldn't be read (${e::class.simpleName}); the lookup will find one"
            }
            null
        }

    /**
     * The sharing app's preview picture, kept as the item's picture (step 1, FR-015a). Best effort:
     * the item is already saved, so a picture that can't be read or stored is skipped (review M1).
     */
    @Suppress("TooGenericExceptionCaught") // Only storage failures are handled; the rest is rethrown.
    private fun keepSharedPicture(
        library: LibraryConnection,
        itemId: String,
        image: ByteArray,
    ) {
        try {
            if (!lookups.keepSharedPicture(library, itemId, image)) {
                coreLog.i { "The sharing app's picture couldn't be used; the lookup will find one" }
            }
        } catch (e: Exception) {
            if (!e.isStorageFailure()) throw e
            coreLog.w {
                "The sharing app's picture couldn't be kept (${e::class.simpleName}); the lookup will find one"
            }
        }
    }

    private fun save(
        library: LibraryConnection,
        entry: CaptureInbox.Entry,
        link: ParsedLink,
    ): CaptureOutcome {
        val db = library.database
        val now = platform.clock.now().toEpochMilliseconds()
        val recognition = SourceRecognizer.recognize(link.url, platform.supportsShows).let(SharedShow::keyed)
        // Worked out with the save, from what's already in hand (FR-027b).
        val sharingApp = SharingAppDetector.detect(entry.reportedApp, entry.text, recognition.source)
        return db.transactionWithResult {
            // Applied before (the app stopped before deleting the file): nothing more to do.
            db.engagementEventQueries
                .itemOfEvent(entry.id)
                .executeAsOneOrNull()
                ?.let { return@transactionWithResult CaptureOutcome.Saved(it) }
            val existing = db.contentItemQueries.liveIdByIdentity(recognition.identityKey).executeAsOneOrNull()
            val itemId = existing ?: Validation.newId()
            if (existing != null) {
                bump(library, existing, entry, link, now)
            } else {
                val isShow = recognition.kind == ItemKind.Show
                val item =
                    ContentItem(
                        id = itemId,
                        kind = recognition.kind,
                        source = recognition.source,
                        url = if (isShow) SharedShow.address(recognition, link.url) else link.url,
                        localRef = null,
                        title = link.title,
                        thumbnailUrl = null,
                        durationSeconds = null,
                        // A show is filled by its first check, not by a page lookup (spec US5).
                        enrichmentStatus = if (isShow) EnrichmentStatus.Done else EnrichmentStatus.Pending,
                        savedAt = entry.receivedAt,
                        createdAt = now,
                        updatedAt = now,
                        identityKey = recognition.identityKey,
                        sharedText = link.sharedText,
                        sharedFromApp = sharingApp.key,
                        sharedFromBasis = sharingApp.basis,
                    )
                val valid = Validation.validate(item)
                db.contentItemQueries.insert(valid.toRow())
                if (isShow) {
                    // Saved at once, nothing sent; the first check reads it (Constitution II, research R6).
                    val pending = SourceRecognizer.appleShowId(recognition.identityKey)?.let(AppleLookup::pending)
                    ShowsRepository(library).insertPending(itemId, requireNotNull(valid.url), pending, now)
                } else {
                    val lookup = DetailsLookup(itemId, LookupPurpose.Details, 0, now, null, now, now)
                    db.detailsLookupQueries.insert(Validation.validate(lookup).toRow())
                }
            }
            val saved = EngagementEvent(entry.id, itemId, EventType.Saved, entry.receivedAt, null, false, now)
            db.engagementEventQueries.insert(Validation.validate(saved).toRow())
            if (existing != null) CaptureOutcome.AlreadySaved(itemId) else CaptureOutcome.Saved(itemId)
        }
    }

    /** A repeat share: the item moves up (never down) and keeps any new text, validated (invariant 4). */
    private fun bump(
        library: LibraryConnection,
        itemId: String,
        entry: CaptureInbox.Entry,
        link: ParsedLink,
        now: Long,
    ) {
        val queries = library.database.contentItemQueries
        val item = queries.selectById(itemId).executeAsOne().toDomain()
        // Only the fields this write changes are checked: an older row failing a newer rule elsewhere
        // must not stop a repeat share (re-review L2; invariant 4 for what's written).
        val bumped =
            item.copy(
                savedAt = maxOf(item.savedAt, entry.receivedAt),
                sharedText = SharedText.merge(item.sharedText, link.sharedText),
                updatedAt = now,
            )
        Validation.validateSharedText(bumped.sharedText)
        queries.bumpSaved(savedAt = bumped.savedAt, sharedText = bumped.sharedText, updatedAt = now, id = itemId)
    }

    /** Adds new shared text to what's kept, without repeating it, within the limit. */
    companion object {
        /** How long a share waits for the library before it's confirmed as queued (research.md R1). */
        const val DEFAULT_DEADLINE_MILLIS = 700L

        /** Drains a share may fail for unexpected reasons before it's set aside (review H1). */
        const val MAX_APPLY_FAILURES = 5
        private const val MIN_FREE_BYTES = 1L * 1024 * 1024
    }
}
