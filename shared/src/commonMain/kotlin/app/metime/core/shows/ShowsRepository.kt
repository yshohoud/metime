package app.metime.core.shows

import app.metime.core.capture.LinkNormalizer
import app.metime.core.capture.SharedText
import app.metime.core.library.LibraryConnection
import app.metime.core.library.model.ContentItem
import app.metime.core.library.model.EnrichmentStatus
import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.ItemState
import app.metime.core.library.model.Validation
import app.metime.core.library.model.ValidationException
import app.metime.core.library.model.toDomain
import app.metime.core.library.model.toRow
import app.metime.core.logging.coreLog
import app.metime.db.Feed_episode
import app.metime.db.Feed_show

/**
 * Shows and their episodes in the library (data-model.md feed_show, feed_episode). Callers run
 * it on the library thread; every write that touches more than one row is one transaction (T017).
 */
@Suppress("TooManyFunctions") // One repository for the show tables, as the contract describes them.
internal class ShowsRepository(
    private val connection: LibraryConnection,
) {
    private val db get() = connection.database

    /** What a check needs to know about a show before fetching it. */
    data class FetchInfo(
        val itemId: String,
        val feedUrl: String,
        val etag: String?,
        val lastModified: String?,
        val hasCredentials: Boolean,
        val needsSignIn: Boolean,
        val pendingLookup: String?,
        val firstFilled: Boolean,
    )

    /** Fetch metadata from a successful read (contracts/feed-fetch.md "Returned to the core"). */
    data class FetchMeta(
        val etag: String?,
        val lastModified: String?,
        /** The feed's address after a permanent move (301/308 or `itunes:new-feed-url`), if it moved. */
        val movedTo: String?,
    )

    /** The live show a feed address already is (FR-014), or null. */
    fun liveShowFor(feedUrl: String): String? =
        db.contentItemQueries.liveIdByIdentity(identityKey(feedUrl)).executeAsOneOrNull()

    fun fetchInfo(itemId: String): FetchInfo? {
        val row = db.feedShowQueries.showScreen(itemId).executeAsOneOrNull() ?: return null
        if (row.deleted_at != null) return null
        return FetchInfo(
            itemId = row.item_id,
            feedUrl = row.feed_url,
            etag = row.etag,
            lastModified = row.last_modified,
            hasCredentials = row.has_credentials == 1L,
            needsSignIn = row.needs_sign_in == 1L,
            pendingLookup = row.pending_lookup,
            firstFilled = row.first_filled == 1L,
        )
    }

    /**
     * Saves a new show read from [feedUrl] with its first episodes (FR-010, FR-033): one item of
     * kind `show` and its `feed_show` row, then the merge, in one transaction. Returns its id.
     */
    fun create(
        feedUrl: String,
        feed: ParsedFeed,
        meta: FetchMeta,
        hasCredentials: Boolean,
        now: Long,
    ): CreateResult =
        db.transactionWithResult {
            val address = meta.movedTo ?: feedUrl
            liveShowFor(address)?.let { return@transactionWithResult CreateResult.AlreadyThere(it) }
            val item =
                Validation.validate(
                    ContentItem(
                        id = Validation.newId(),
                        kind = ItemKind.Show,
                        source = SOURCE,
                        url = address,
                        localRef = null,
                        title = feed.title ?: FeedUrls.host(address) ?: address.take(TITLE_FALLBACK_MAX),
                        thumbnailUrl = feed.artworkUrl,
                        durationSeconds = null,
                        enrichmentStatus = EnrichmentStatus.Done,
                        savedAt = now,
                        createdAt = now,
                        updatedAt = now,
                        identityKey = identityKey(address),
                    ),
                )
            db.contentItemQueries.insert(item.toRow())
            db.feedShowQueries.insert(emptyShow(item.id, address, null, hasCredentials, now))
            val added = merge(item.id, feed, meta.copy(movedTo = null), now)
            CreateResult.Created(item.id, added)
        }

    /**
     * The `feed_show` row of a show saved from the share sheet before anything is read (spec US5,
     * Constitution II): pending, with Apple's lookup still to do when [pendingLookup] is set.
     * Runs inside the capture's transaction.
     */
    fun insertPending(
        itemId: String,
        feedUrl: String,
        pendingLookup: String?,
        now: Long,
    ) {
        db.feedShowQueries.insert(emptyShow(itemId, feedUrl, pendingLookup, hasCredentials = false, now = now))
    }

    /**
     * Apple's lookup named [feedUrl] (research R6, F3): the show takes that address. When another
     * live show already is that feed, this one was a repeat: it's removed and that show moves up,
     * as a repeat share would (FR-014). Null when the show is gone.
     */
    fun resolveLookup(
        itemId: String,
        feedUrl: String,
        now: Long,
    ): LookupResolution? =
        db.transactionWithResult {
            val item =
                db.contentItemQueries
                    .selectById(itemId)
                    .executeAsOneOrNull()
                    ?.toDomain()
                    ?.takeIf { it.deletedAt == null } ?: return@transactionWithResult null
            liveShowFor(feedUrl)?.takeIf { it != itemId }?.let { other ->
                mergeRepeat(itemId, other, now)
                return@transactionWithResult LookupResolution.AlreadyThere(other)
            }
            // Invariant 4: validated as it will be stored; an unusable address is no feed.
            val moved =
                validOrNull { Validation.validate(item.copy(url = feedUrl, identityKey = identityKey(feedUrl))) }
                    ?: return@transactionWithResult LookupResolution.NoFeed
            db.feedShowQueries.setFeedUrl(feedUrl = feedUrl, updatedAt = now, itemId = itemId)
            db.feedShowQueries.setPendingLookup(pendingLookup = null, updatedAt = now, itemId = itemId)
            db.contentItemQueries.setShowAddress(
                url = moved.url,
                identityKey = moved.identityKey,
                updatedAt = now,
                id = itemId,
            )
            LookupResolution.Resolved
        }

    /**
     * A shared show that turned out to be [keptId] (FR-014): what was shared with it, its history,
     * notes and playlist places move to [keptId], which moves up, and the repeat goes, as a repeat
     * share would (invariant 6). The repeat has no episodes yet (it was never read).
     */
    fun mergeRepeat(
        repeatId: String,
        keptId: String,
        now: Long,
    ) = db.transaction {
        val repeat = db.contentItemQueries.selectById(repeatId).executeAsOne()
        val kept = db.contentItemQueries.selectById(keptId).executeAsOne()
        val sharedText = SharedText.merge(kept.shared_text, repeat.shared_text)
        Validation.validateSharedText(sharedText)
        db.engagementEventQueries.moveToItem(toItem = keptId, fromItem = repeatId)
        db.noteQueries.moveToItem(toItem = keptId, fromItem = repeatId)
        db.playlistQueries.moveEntriesToItem(toItem = keptId, fromItem = repeatId)
        db.contentItemQueries.bumpSaved(
            savedAt = maxOf(kept.saved_at, repeat.saved_at),
            sharedText = sharedText,
            updatedAt = now,
            id = keptId,
        )
        // Its feed_show row goes with it (cascade).
        db.contentItemQueries.deleteById(repeatId)
    }

    sealed interface LookupResolution {
        data object Resolved : LookupResolution

        data object NoFeed : LookupResolution

        data class AlreadyThere(
            val itemId: String,
        ) : LookupResolution
    }

    sealed interface CreateResult {
        data class Created(
            val itemId: String,
            val added: Int,
        ) : CreateResult

        data class AlreadyThere(
            val itemId: String,
        ) : CreateResult
    }

    /**
     * Applies a read feed to a stored show (research R7) with its fetch metadata, in one
     * transaction. Returns the number of episodes added, or null when the show is gone.
     */
    fun applyFeed(
        itemId: String,
        feed: ParsedFeed,
        meta: FetchMeta,
        now: Long,
    ): Int? =
        db.transactionWithResult {
            val info = fetchInfo(itemId) ?: return@transactionWithResult null
            meta.movedTo?.takeIf { it != info.feedUrl }?.let { moveTo(itemId, it, now) }
            merge(itemId, feed, meta, now)
        }

    /** Moves the show to [url] (FR-063); its validators no longer apply. */
    fun moveTo(
        itemId: String,
        url: String,
        now: Long,
    ) {
        if (!canMoveTo(itemId, url)) return
        val item =
            db.contentItemQueries
                .selectById(itemId)
                .executeAsOne()
                .toDomain()
        // Invariant 4: the item as it would be, validated before it's written; an invalid address isn't taken.
        val moved = validOrNull { Validation.validate(item.copy(url = url, identityKey = identityKey(url))) } ?: return
        db.feedShowQueries.setFeedUrl(feedUrl = url, updatedAt = now, itemId = itemId)
        db.contentItemQueries.setShowAddress(
            url = moved.url,
            identityKey = moved.identityKey,
            updatedAt = now,
            id = itemId,
        )
    }

    private fun emptyShow(
        itemId: String,
        feedUrl: String,
        pendingLookup: String?,
        hasCredentials: Boolean,
        now: Long,
    ) = Feed_show(
        item_id = itemId,
        show_type = ShowType.PENDING.raw,
        feed_url = feedUrl,
        pending_lookup = pendingLookup,
        author = null,
        description = null,
        web_url = null,
        artwork_url = null,
        etag = null,
        last_modified = null,
        last_checked_at = null,
        last_success_at = null,
        last_outcome = null,
        needs_sign_in = 0,
        has_credentials = if (hasCredentials) 1 else 0,
        episode_count = 0,
        new_count = 0,
        first_filled = 0,
        older_not_kept = 0,
        created_at = now,
        updated_at = now,
    )

    private fun merge(
        itemId: String,
        feed: ParsedFeed,
        meta: FetchMeta,
        now: Long,
    ): Int {
        val show = db.feedShowQueries.selectById(itemId).executeAsOne()
        val stored =
            db.feedEpisodeQueries.mergeRows(itemId).executeAsList().map {
                FeedMerge.StoredEpisode(
                    id = it.id,
                    key = it.episode_key,
                    title = it.title,
                    summary = it.summary,
                    contentIsFull = it.content_is_full == 1L,
                    publishedAt = it.published_at,
                    feedOrder = it.feed_order,
                    durationSeconds = it.duration_seconds,
                    mediaUrl = it.media_url,
                    mediaType = it.media_type,
                    mediaMime = it.media_mime,
                    webUrl = it.web_url,
                    artworkUrl = it.artwork_url,
                    state = it.state,
                    progressSeconds = it.progress_seconds,
                    inFeed = it.in_feed == 1L,
                    contentHash = it.content_hash,
                    hasEvents = it.has_events,
                    inPlaylist = it.in_playlist,
                )
            }
        val plan =
            FeedMerge.plan(
                stored = stored,
                items = feed.items,
                firstFill = show.first_filled == 0L,
                wasOlderNotKept = show.older_not_kept == 1L,
                partial = feed.partial,
                newId = Validation::newId,
            )
        applyPlan(itemId, plan, now)
        db.feedShowQueries.updateShowFields(
            showType = feed.type.raw,
            author = feed.author,
            description = feed.description,
            webUrl = feed.webUrl,
            artworkUrl = feed.artworkUrl ?: show.artwork_url,
            olderNotKept = if (plan.olderNotKept) 1 else 0,
            updatedAt = now,
            itemId = itemId,
        )
        updateItem(itemId, feed, now)
        db.feedShowQueries.updateFetchMeta(
            etag = meta.etag,
            lastModified = meta.lastModified,
            checkedAt = now,
            successAt = now,
            outcome = CheckOutcome.OK.raw,
            itemId = itemId,
        )
        recount(itemId)
        return plan.inserts.size
    }

    private fun applyPlan(
        itemId: String,
        plan: FeedMerge.Plan,
        now: Long,
    ) {
        val episodes = db.feedEpisodeQueries
        for (insert in plan.inserts) episodes.insert(episodeRow(itemId, insert, now))
        for (update in plan.updates) {
            val item = update.item
            episodes.updateFromFeed(
                title = item.title,
                summary = item.summary,
                content = item.content,
                contentHash = FeedMerge.contentHash(item.content),
                contentIsFull = if (item.contentIsFull) 1 else 0,
                publishedAt = item.publishedAt,
                feedOrder = update.feedOrder,
                durationSeconds = item.durationSeconds,
                mediaUrl = item.mediaUrl,
                mediaType = item.mediaKind?.raw,
                mediaMime = item.mediaMime,
                webUrl = item.webUrl,
                artworkUrl = item.artworkUrl,
                updatedAt = now,
                id = update.id,
            )
        }
        for (reorder in plan.reorders) episodes.setFeedOrder(feedOrder = reorder.feedOrder, id = reorder.id)
        for (id in plan.notInFeed) episodes.setNotInFeed(updatedAt = now, id = id)
        for (id in plan.deletes) episodes.deleteById(id)
    }

    /** The show's title and artwork on its Library card, from the feed when it gives them. */
    private fun updateItem(
        itemId: String,
        feed: ParsedFeed,
        now: Long,
    ) {
        val item = db.contentItemQueries.selectById(itemId).executeAsOne()
        val title = feed.title ?: item.title
        val artwork = feed.artworkUrl ?: item.thumbnail_url
        if (title != item.title || artwork != item.thumbnail_url) {
            // Invariant 4: validated as the whole item; an invalid title or picture keeps the old ones.
            val changed =
                validOrNull { Validation.validate(item.toDomain().copy(title = title, thumbnailUrl = artwork)) }
                    ?: return
            db.contentItemQueries.setShowDetails(
                title = changed.title,
                thumbnailUrl = changed.thumbnailUrl,
                updatedAt = now,
                id = itemId,
            )
        }
    }

    /** Keeps `episode_count` and `new_count` true to the episodes (research R7, R12). */
    fun recount(itemId: String) {
        db.feedShowQueries.setCounts(
            episodeCount = db.feedEpisodeQueries.countForShow(itemId).executeAsOne(),
            newCount = db.feedEpisodeQueries.countNewForShow(itemId).executeAsOne(),
            itemId = itemId,
        )
    }

    /** A check that read nothing new: only when and how it went change (research R7, 304). */
    fun recordCheck(
        itemId: String,
        outcome: CheckOutcome,
        now: Long,
    ) {
        db.feedShowQueries.checked(checkedAt = now, outcome = outcome.raw, itemId = itemId)
    }

    fun setSignIn(
        itemId: String,
        needsSignIn: Boolean,
        hasCredentials: Boolean,
        now: Long,
    ) {
        db.feedShowQueries.setSignIn(
            needsSignIn = if (needsSignIn) 1 else 0,
            hasCredentials = if (hasCredentials) 1 else 0,
            updatedAt = now,
            itemId = itemId,
        )
    }

    /** Shows among [ids] last checked before [before] (research R11). */
    fun dueAmong(
        ids: Collection<String>,
        before: Long,
    ): List<String> = if (ids.isEmpty()) emptyList() else db.feedShowQueries.dueAmong(ids, before).executeAsList()

    fun show(itemId: String): Show? {
        val row = db.feedShowQueries.showScreen(itemId).executeAsOneOrNull() ?: return null
        if (row.deleted_at != null) return null
        return Show(
            itemId = row.item_id,
            type = ShowType.from(row.show_type),
            title = row.title,
            author = row.author,
            descriptionHtml = row.description,
            descriptionText = row.description?.let(FeedContentSanitizer::plainText)?.takeIf { it.isNotEmpty() },
            webUrl = row.web_url,
            artworkUrl = row.artwork_url ?: row.thumbnail_url,
            keptPicturePath = null,
            feedHost = FeedUrls.host(row.feed_url).orEmpty(),
            episodeCount = row.episode_count.toInt(),
            newCount = row.new_count.toInt(),
            needsSignIn = row.needs_sign_in == 1L,
            hasCredentials = row.has_credentials == 1L,
            lastCheckedAt = row.last_checked_at,
            lastSuccessAt = row.last_success_at,
            lastOutcome = CheckOutcome.from(row.last_outcome),
            olderNotKept = row.older_not_kept == 1L,
        )
    }

    /** A page of episodes in display order (FR-030). */
    fun episodes(
        itemId: String,
        offset: Int,
        limit: Int,
    ): EpisodePageOfList {
        val rows = db.feedEpisodeQueries.page(itemId, (limit + 1).toLong(), offset.toLong()).executeAsList()
        val episodes =
            rows.take(limit).map {
                Episode(
                    id = it.id,
                    showId = it.show_id,
                    title = it.title,
                    summary = it.summary,
                    publishedAt = it.published_at,
                    durationSeconds = it.duration_seconds,
                    media = MediaKind.from(it.media_type),
                    webUrl = it.web_url,
                    artworkUrl = it.artwork_url,
                    state = ItemState.from(it.state),
                    progressSeconds = it.progress_seconds,
                    isNew = it.is_new == 1L,
                    inFeed = it.in_feed == 1L,
                    contentIsFull = it.content_is_full == 1L,
                    hasContent = it.has_content,
                )
            }
        return EpisodePageOfList(episodes, nextOffset = if (rows.size > limit) offset + limit else null)
    }

    companion object {
        /** content_item.source for shows (data-model.md). */
        const val SOURCE = "rss"
        private const val TITLE_FALLBACK_MAX = 500

        /**
         * A show's identity (FR-014, research R6): its feed address, normalised. Prefixed so a web
         * link saved earlier to the same address (feature 003 saved feeds as links) stays its own item.
         */
        fun identityKey(feedUrl: String): String = "show:" + LinkNormalizer.identity(LinkNormalizer.normalize(feedUrl))
    }
}

/** A new episode row (data-model.md feed_episode). */
private fun episodeRow(
    showId: String,
    insert: FeedMerge.Insert,
    now: Long,
): Feed_episode {
    val item = insert.item
    return Feed_episode(
        id = insert.id,
        show_id = showId,
        episode_key = item.key,
        title = item.title,
        summary = item.summary,
        content = item.content,
        content_hash = FeedMerge.contentHash(item.content),
        content_is_full = if (item.contentIsFull) 1 else 0,
        published_at = item.publishedAt,
        feed_order = insert.feedOrder,
        duration_seconds = item.durationSeconds,
        media_url = item.mediaUrl,
        media_type = item.mediaKind?.raw,
        media_mime = item.mediaMime,
        web_url = item.webUrl,
        artwork_url = item.artworkUrl,
        state = ItemState.Unplayed.raw,
        progress_seconds = 0,
        is_new = if (insert.isNew) 1 else 0,
        in_feed = 1,
        first_seen_at = now,
        updated_at = now,
    )
}

/** Runs [block]; a value that fails validation (invariant 4) is logged by field and not used. */
private inline fun <T> validOrNull(block: () -> T): T? =
    try {
        block()
    } catch (e: ValidationException) {
        coreLog.w { "A show's details weren't changed: ${e.field} fails validation" }
        null
    }

/** Another live show at [url] keeps its own address: both stay, never merged (FR-063). */
internal fun ShowsRepository.canMoveTo(
    itemId: String,
    url: String,
): Boolean = liveShowFor(url).let { it == null || it == itemId }
