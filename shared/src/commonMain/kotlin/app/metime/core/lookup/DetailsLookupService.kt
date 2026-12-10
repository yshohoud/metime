package app.metime.core.lookup

import app.metime.core.feed.TestPictureAddresses
import app.metime.core.library.LibraryConnection
import app.metime.core.library.model.ContentItem
import app.metime.core.library.model.EnrichmentStatus
import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.LookupPurpose
import app.metime.core.platform.PlatformServices
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive

/**
 * Looks up saved items' details (FR-015–FR-018, research.md R6, contracts/capture-api.md). The core
 * decides what to ask and keeps what's found; each app's fetcher only performs the requests. One
 * attempt runs the steps in order until a title and picture are found, and keeps every detail as
 * soon as it's found (FR-015b).
 */
class DetailsLookupService internal constructor(
    private val platform: PlatformServices,
    private val dispatcher: CoroutineDispatcher,
    private val connection: () -> LibraryConnection?,
    /** Test addresses kept as they are (debug builds and tests only, invariant 15). */
    private val testAddresses: () -> TestPictureAddresses? = { null },
) {
    private val planner by lazy { LookupPlanner(platform.lookup.hasSystemLinkPreview, testAddresses()) }

    private fun store(): LookupStore? = connection()?.let { LookupStore(platform, it) }

    /** Requests for lookups due now, oldest first. Empty when the library isn't open. */
    @Throws(Exception::class)
    suspend fun due(limit: Int = DUE_LIMIT): List<LookupRequest> =
        withContext(dispatcher) {
            val store = store() ?: return@withContext emptyList()
            val now = store.now()
            store.transaction {
                store.library.database.detailsLookupQueries
                    .due(now, limit.toLong())
                    .executeAsList()
                    .mapNotNull { row ->
                        handOut(
                            store,
                            row.item_id,
                            LookupPurpose.from(row.purpose),
                            row.attempts.toInt() + 1,
                            now,
                        )
                    }
            }
        }

    /** The request for one due lookup, leased so it isn't handed out twice (review M4); null removes a dead entry. */
    private fun handOut(
        store: LookupStore,
        itemId: String,
        purpose: LookupPurpose,
        attempt: Int,
        now: Long,
    ): LookupRequest? {
        val item = store.item(itemId)
        if (item != null && attempt > RetrySchedule.MAX_ATTEMPTS) {
            // Attempts that never finished (the app was stopped mid-way) still end (re-review M2).
            store.retryOrGiveUp(item, purpose, attempt, "unfinished")
            return null
        }
        val request = item?.let { firstRequest(it, purpose, attempt) }
        if (request == null) {
            // Nothing to run (a picture lookup without a picture address): it would only block the queue.
            store.remove(itemId, purpose)
        } else {
            store.lease(itemId, purpose, request.attempt, now + LEASE_MILLIS)
        }
        return request
    }

    /** When the next lookup is due, or null if none is waiting. */
    @Throws(Exception::class)
    suspend fun nextDueAt(): Long? =
        withContext(dispatcher) {
            store()
                ?.library
                ?.database
                ?.detailsLookupQueries
                ?.nextDue()
                ?.executeAsOneOrNull()
                ?.next
        }

    /** Feeds a step's response back: keeps what's found and says what to do next. */
    @Throws(Exception::class)
    suspend fun complete(
        request: LookupRequest,
        response: FetchResponse,
    ): LookupProgress {
        val item = withContext(dispatcher) { store()?.item(request.itemId) }
        // Deleted meanwhile: its lookup was cancelled; nothing found here brings it back.
        if (item == null || item.deletedAt != null) return LookupProgress(LookupResult.NothingUsable, null)
        if (request.step == LookupStep.KEEP_PICTURE) {
            return withContext(dispatcher) {
                val store = store() ?: return@withContext LookupProgress(LookupResult.Retry("closed"), null)
                if (isStale(store, request)) return@withContext STALE
                LookupProgress(keepFetchedPicture(store, item, request, response), null)
            }
        }
        // Pages are parsed off the library thread, so library work never waits on them (review H3).
        val result =
            withContext(Dispatchers.Default) { Responses.interpret(item.source, request, response, testAddresses()) }
        return withContext(dispatcher) {
            val store = store() ?: return@withContext LookupProgress(LookupResult.Retry("closed"), null)
            if (isStale(store, request)) return@withContext STALE
            val current =
                store.item(request.itemId)?.takeIf { it.deletedAt == null }
                    ?: return@withContext LookupProgress(LookupResult.NothingUsable, null)
            // The short link is an item already saved: the two become one (research.md R5). When the
            // other item is kept, this lookup has nothing left to do; otherwise it carries on with
            // the merged item.
            val item =
                DuplicateMerge(store, KeptPictures(platform)).afterMerge(current, result)
                    ?: return@withContext LookupProgress(result, null)
            completeDetailsStep(store, item, request, response, result)
        }
    }

    /** The device has no connection: the attempt isn't counted (FR-017). */
    @Throws(Exception::class)
    suspend fun skippedOffline(request: LookupRequest) =
        withContext(dispatcher) {
            // Gives the lease back: the attempt isn't counted and the lookup is due again at once (re-review M2).
            val purpose =
                if (request.step ==
                    LookupStep.KEEP_PICTURE
                ) {
                    LookupPurpose.KeepPicture
                } else {
                    LookupPurpose.Details
                }
            store()?.let { it.lease(request.itemId, purpose, request.attempt - 1, it.now()) }
            Unit
        }

    /**
     * The Library's picture loader fetched this picture for an on-screen card whose picture isn't
     * kept yet (items from before this feature, or one lost in a cloud restore): keep it (FR-015b).
     */
    @Throws(Exception::class)
    suspend fun keepShownPicture(
        itemId: String,
        encoded: ByteArray,
    ) = withContext(dispatcher) {
        val store = store() ?: return@withContext
        val item = store.item(itemId)?.takeUnless(store::isPictureKept) ?: return@withContext
        store.keep(item, encoded, step = null)
    }

    /** Keeps a picture the share brought with it (step 1, research.md R6a). False when it can't be used. */
    internal fun keepSharedPicture(
        library: LibraryConnection,
        itemId: String,
        encoded: ByteArray,
    ): Boolean {
        val store = LookupStore(platform, library)
        return store.item(itemId)?.let { store.keep(it, encoded, step = STEP_SHARING_APP) } ?: false
    }

    /**
     * The first request a background download can make for [itemId] right after it's saved
     * (research.md R7): the source's details or the item's own page, never the system preview, and
     * never a media or document file, whose size a background download can't cap.
     */
    internal fun backgroundRequest(
        library: LibraryConnection,
        itemId: String,
    ): LookupRequest? {
        val store = LookupStore(platform, library)
        // Only a lookup nobody has started yet (batch 3 review M4), and never a media or document file.
        val item =
            store
                .item(itemId)
                ?.takeIf { store.attempts(itemId, LookupPurpose.Details) == 0 && !isMediaFile(it) }
        val request =
            item?.let { found ->
                planner
                    .steps(LookupPlanner.Target.of(found))
                    .filter { it != LookupStep.SYSTEM_LINK_PREVIEW }
                    .firstNotNullOfOrNull { planner.request(LookupPlanner.Target.of(found), it, 1) }
            }
        // Leased while the system downloads it, so the app doesn't make the same request meanwhile.
        request?.let { store.lease(itemId, LookupPurpose.Details, it.attempt, store.now() + BACKGROUND_LEASE_MILLIS) }
        return request
    }

    private fun firstRequest(
        item: ContentItem,
        purpose: LookupPurpose,
        attempt: Int,
    ): LookupRequest? =
        when (purpose) {
            LookupPurpose.KeepPicture -> item.thumbnailUrl?.let { planner.pictureRequest(item.id, it, attempt) }
            LookupPurpose.Details -> {
                val havePicture = Metadata.isPictureKept(item.metadata) || item.thumbnailUrl != null
                planner
                    .steps(LookupPlanner.Target.of(item))
                    .firstNotNullOfOrNull { planner.request(LookupPlanner.Target.of(item), it, attempt) }
                    ?.copy(foundPicture = havePicture)
            }
            is LookupPurpose.Unknown -> null // From a newer version: kept, not run (invariant 5).
        }

    private fun completeDetailsStep(
        store: LookupStore,
        item: ContentItem,
        request: LookupRequest,
        response: FetchResponse,
        result: LookupResult,
    ): LookupProgress {
        val found = (result as? LookupResult.Found)?.details
        val image = (response as? FetchResponse.SystemPreview)?.image
        store.transaction {
            if (found != null) applyDetails(store, item, found, request)
            // Re-read: the details just kept are part of the item now.
            if (image !=
                null
            ) {
                store
                    .item(
                        item.id,
                    )?.takeUnless(store::isPictureKept)
                    ?.let { store.keep(it, image, STEP_SYSTEM_PREVIEW) }
            }
        }
        val progress =
            request.copy(
                foundTitle = request.foundTitle || found?.title != null,
                foundPicture = request.foundPicture || found?.pictureUrl != null || image != null,
                foundAnything = request.foundAnything || image != null || found?.isFinding() == true,
                sawRetryableFailure = request.sawRetryableFailure || result is LookupResult.Retry,
            )
        val done = result is LookupResult.Gone || (progress.foundTitle && progress.foundPicture)
        val next = if (done) null else planner.next(LookupPlanner.Target.of(item), progress)
        if (next == null) finishAttempt(store, item.id, progress, result)
        return LookupProgress(result, next)
    }

    /** Keeps what [details] adds: the first title found this attempt, and anything still missing. */
    private fun applyDetails(
        store: LookupStore,
        item: ContentItem,
        details: ItemDetails,
        request: LookupRequest,
    ) {
        val identity = store.resolvedIdentity(item, details.resolvedIdentityKey) ?: item.identityKey
        // Sites that hide their pages answer with a login page: its title is never the item's (FR-017a).
        val title =
            details.title?.takeUnless {
                request.step == LookupStep.OWN_PAGE && item.source in RESTRICTED_SOURCES
            }
        val pictureStep = if (request.step == LookupStep.SOURCE_DETAILS) STEP_SOURCE else STEP_OWN_PAGE
        val newPicture =
            item.thumbnailUrl == null && details.pictureUrl != null && !Metadata.isPictureKept(item.metadata)
        val updates =
            mapOf(
                "word_count" to details.wordCount?.let(::JsonPrimitive),
                "author" to details.author?.let(::JsonPrimitive),
                "site_name" to details.siteName?.let(::JsonPrimitive),
                "followable_feed" to details.followableFeed?.let(::JsonPrimitive),
                "picture_step" to JsonPrimitive(pictureStep).takeIf { newPicture },
            )
        store.write(
            item.copy(
                title = title?.takeIf { !request.foundTitle } ?: item.title,
                thumbnailUrl = item.thumbnailUrl ?: details.pictureUrl,
                durationSeconds = item.durationSeconds ?: details.durationSeconds,
                kind =
                    if (item.kind == ItemKind.Link &&
                        item.source == "web" &&
                        details.kind != null
                    ) {
                        details.kind
                    } else {
                        item.kind
                    },
                metadata = Metadata.with(item.metadata, updates),
                identityKey = identity,
                visibility = details.visibilityFor(item),
                embeddable = details.embeddable ?: item.embeddable,
                updatedAt = store.now(),
            ),
        )
    }

    /** Ends the attempt: done when anything was found, retried later when only failures were seen. */
    private fun finishAttempt(
        store: LookupStore,
        itemId: String,
        request: LookupRequest,
        result: LookupResult,
    ) = store.transaction {
        val item = store.item(itemId) ?: return@transaction
        when {
            result is LookupResult.Gone && !request.foundAnything -> {
                store.remove(itemId, LookupPurpose.Details)
                store.write(item.copy(enrichmentStatus = store.failedUnlessDone(item), updatedAt = store.now()))
            }
            !request.foundAnything && request.sawRetryableFailure -> {
                val outcome = (result as? LookupResult.Retry)?.outcome ?: "network"
                store.retryOrGiveUp(item, LookupPurpose.Details, request.attempt, outcome)
            }
            else -> {
                store.remove(itemId, LookupPurpose.Details)
                store.write(item.copy(enrichmentStatus = EnrichmentStatus.Done, updatedAt = store.now()))
                if (item.thumbnailUrl != null && !store.isPictureKept(item)) store.queueKeepPicture(itemId)
            }
        }
    }

    private fun keepFetchedPicture(
        store: LookupStore,
        item: ContentItem,
        request: LookupRequest,
        response: FetchResponse,
    ): LookupResult =
        store.transaction {
            val failure = (response as? FetchResponse.Failure)?.let { Responses.failure(it.kind) }
            when {
                failure is LookupResult.Retry ->
                    failure.also {
                        store.retryOrGiveUp(item, LookupPurpose.KeepPicture, request.attempt, it.outcome)
                    }
                response !is FetchResponse.Body || response.status !in Responses.HTTP_OK || response.truncated ->
                    LookupResult.NothingUsable.also { store.remove(item.id, LookupPurpose.KeepPicture) }
                store.isPictureKept(item) || store.keep(item, response.bytes, step = null) ->
                    LookupResult.Found(ItemDetails()).also { store.remove(item.id, LookupPurpose.KeepPicture) }
                else ->
                    LookupResult.Retry("unusable").also {
                        store.retryOrGiveUp(item, LookupPurpose.KeepPicture, request.attempt, it.outcome)
                    }
            }
        }

    internal companion object {
        const val DUE_LIMIT = 10
        const val STEP_SHARING_APP = 1
        const val STEP_SOURCE = 2
        const val STEP_SYSTEM_PREVIEW = 3
        const val STEP_OWN_PAGE = 4

        /** A handed-out lookup comes due again after this, if it never completed (review M4). */
        const val LEASE_MILLIS = 10L * 60 * 1_000

        /** A background download's lease: its 60-second limit plus time for iOS to wake the app. */
        const val BACKGROUND_LEASE_MILLIS = 2L * 60 * 1_000

        private val STALE = LookupProgress(LookupResult.Retry("stale"), null)

        /**
         * Sites whose own pages are login walls for MeTime's requests (FR-017a). Facebook isn't one:
         * its post pages have Open Graph tags, and [FacebookPage] drops its login page's title.
         */
        val RESTRICTED_SOURCES = setOf("instagram", "x", "threads")
        val MEDIA_EXTENSIONS =
            listOf(
                ".mp4",
                ".mov",
                ".m4v",
                ".webm",
                ".mkv",
                ".mp3",
                ".m4a",
                ".aac",
                ".wav",
                ".flac",
                ".pdf",
                ".zip",
                ".epub",
            )
    }
}

/**
 * An answer to an attempt that's no longer the current one (a background download finishing after
 * the app has tried again, or after the lookup finished): it changes nothing (batch 3 review M4).
 */
internal fun isStale(
    store: LookupStore,
    request: LookupRequest,
): Boolean {
    val purpose = if (request.step == LookupStep.KEEP_PICTURE) LookupPurpose.KeepPicture else LookupPurpose.Details
    // No row: the lookup already finished (or was cancelled), so a late answer changes nothing.
    return store.attempts(request.itemId, purpose) != request.attempt
}

/** A video, audio or document file, whose size a background download can't cap. */
private fun isMediaFile(item: ContentItem): Boolean {
    val path =
        item.url
            .orEmpty()
            .substringBefore('?')
            .substringBefore('#')
            .lowercase()
    return DetailsLookupService.MEDIA_EXTENSIONS.any { path.endsWith(it) }
}
