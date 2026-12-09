package app.metime.core.shows

import okio.ByteString.Companion.encodeUtf8

/**
 * How a read feed changes a show's stored episodes (research R7). Pure: the repository reads
 * what it needs, calls [plan], and applies the result in one transaction.
 */
object FeedMerge {
    /** Episodes kept per show, besides older ones the user used (owner's decision, 2026-12-04). */
    const val EPISODES_MAX = 1_000

    /** What a merge needs about a stored episode (FeedEpisode.sq `mergeRows`). */
    data class StoredEpisode(
        val id: String,
        val key: String,
        val title: String,
        val summary: String?,
        val contentIsFull: Boolean,
        val publishedAt: Long?,
        val feedOrder: Long,
        val durationSeconds: Long?,
        val mediaUrl: String?,
        val mediaType: String?,
        val mediaMime: String?,
        val webUrl: String?,
        val artworkUrl: String?,
        val state: String,
        val progressSeconds: Long,
        val inFeed: Boolean,
        /** [contentHash] of the stored content, so a merge never reads the content itself. */
        val contentHash: String?,
        val hasEvents: Boolean,
        /** In a live playlist (feature 006 research R5): kept like a played episode. */
        val inPlaylist: Boolean = false,
    ) {
        /** Played, part-played, finished, with history or in a playlist: never deleted by a refresh (FR-061). */
        val isUsed: Boolean get() = state != "unplayed" || progressSeconds > 0 || hasEvents || inPlaylist
    }

    data class Insert(
        val id: String,
        val item: ParsedItem,
        val feedOrder: Long,
        val isNew: Boolean,
    )

    /** Fields from the feed replace the stored ones; state, progress, `is_new` and history stay. */
    data class Update(
        val id: String,
        val item: ParsedItem,
        val feedOrder: Long,
    )

    /** Unchanged, but at a new place in the feed or back in it. */
    data class Reorder(
        val id: String,
        val feedOrder: Long,
    )

    data class Plan(
        val inserts: List<Insert>,
        val updates: List<Update>,
        val reorders: List<Reorder>,
        val notInFeed: List<String>,
        val deletes: List<String>,
        val olderNotKept: Boolean,
    ) {
        val isEmpty: Boolean
            get() =
                inserts.isEmpty() &&
                    updates.isEmpty() &&
                    reorders.isEmpty() &&
                    notInFeed.isEmpty() &&
                    deletes.isEmpty()
    }

    /**
     * The changes [items] (in feed order) make to [stored]. On the show's first fill only the
     * newest episode is new (FR-033); later, every inserted one is. The newest [limit] items by
     * display order are kept, plus every older one the user used; [wasOlderNotKept] stays set. A
     * [partial] or empty read only adds and updates.
     */
    @Suppress("LongParameterList") // Each input is named at the one call site.
    fun plan(
        stored: List<StoredEpisode>,
        items: List<ParsedItem>,
        firstFill: Boolean,
        wasOlderNotKept: Boolean,
        limit: Int = EPISODES_MAX,
        partial: Boolean = false,
        newId: () -> String,
    ): Plan {
        val byKey = stored.associateBy { it.key }
        val ordered = items.sortedWith(FeedParser.displayOrder)
        // The newest [limit] by display order, plus any older one the user used (research R7).
        val kept =
            ordered
                .filterIndexed { rank, item -> rank < limit || byKey[item.key]?.isUsed == true }
                .mapTo(HashSet()) { it.key }
        val newest = ordered.firstOrNull { it.key in kept && it.key !in byKey }?.key
        val inserts = ArrayList<Insert>()
        val updates = ArrayList<Update>()
        val reorders = ArrayList<Reorder>()
        items.withIndex().filter { it.value.key in kept }.forEach { (index, item) ->
            val order = index.toLong()
            val old = byKey[item.key]
            when {
                old == null -> inserts += Insert(newId(), item, order, isNew = !firstFill || item.key == newest)
                changed(old, keepMeasured(old, item)) -> updates += Update(old.id, keepMeasured(old, item), order)
                old.feedOrder != order || !old.inFeed -> reorders += Reorder(old.id, order)
            }
        }
        val inFeed = items.mapTo(HashSet()) { it.key }
        // A read cut short, or one with no items (a maintenance page), says nothing about what left
        // the feed: nothing is removed, or it would come back as new (FR-033, FR-062; T076 review).
        val leaving = if (partial || items.isEmpty()) emptyList() else stored.filter { it.key !in kept }
        return Plan(
            inserts = inserts,
            updates = updates,
            reorders = reorders,
            notInFeed = leaving.filter { it.isUsed && it.inFeed && it.key !in inFeed }.map { it.id },
            deletes = leaving.filterNot { it.isUsed }.map { it.id },
            olderNotKept = wasOlderNotKept || kept.size < items.size,
        )
    }

    /** The player's measured length beats the feed's once the user has played the episode. */
    private fun keepMeasured(
        old: StoredEpisode,
        item: ParsedItem,
    ): ParsedItem =
        if (old.isUsed && old.durationSeconds != null) item.copy(durationSeconds = old.durationSeconds) else item

    /** Whether the feed changed what's stored; content by its hash, so a merge never reads it. */
    private fun changed(
        old: StoredEpisode,
        item: ParsedItem,
    ): Boolean =
        old.title != item.title ||
            old.summary != item.summary ||
            old.contentIsFull != item.contentIsFull ||
            old.publishedAt != item.publishedAt ||
            old.durationSeconds != item.durationSeconds ||
            old.mediaUrl != item.mediaUrl ||
            old.mediaType != item.mediaKind?.raw ||
            old.mediaMime != item.mediaMime ||
            old.webUrl != item.webUrl ||
            old.artworkUrl != item.artworkUrl ||
            old.contentHash != contentHash(item.content)

    /** A short fingerprint of an episode's content (data-model.md feed_episode.content_hash). */
    fun contentHash(content: String?): String? = content?.encodeUtf8()?.sha256()?.hex()
}
