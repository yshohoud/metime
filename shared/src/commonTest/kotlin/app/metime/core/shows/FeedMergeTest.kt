package app.metime.core.shows

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** T009 (research R7): how a read feed changes the stored episodes. */
class FeedMergeTest {
    private var ids = 0

    private fun item(
        key: String,
        date: Long? = null,
        title: String = "Episode $key",
        duration: Long? = 600,
        content: String? = "<p>$key</p>",
    ) = ParsedItem(
        key = key,
        title = title,
        summary = "s $key",
        content = content,
        contentIsFull = true,
        publishedAt = date,
        durationSeconds = duration,
        mediaUrl = "https://cdn.example/$key.mp3",
        mediaKind = MediaKind.AUDIO,
        mediaMime = "audio/mpeg",
        webUrl = null,
        artworkUrl = null,
    )

    private fun stored(
        item: ParsedItem,
        order: Int,
        state: String = "unplayed",
        progress: Long = 0,
        events: Boolean = false,
        inFeed: Boolean = true,
        inPlaylist: Boolean = false,
    ) = FeedMerge.StoredEpisode(
        id = "id-${item.key}",
        key = item.key,
        title = item.title,
        summary = item.summary,
        contentIsFull = item.contentIsFull,
        publishedAt = item.publishedAt,
        feedOrder = order.toLong(),
        durationSeconds = item.durationSeconds,
        mediaUrl = item.mediaUrl,
        mediaType = item.mediaKind?.raw,
        mediaMime = item.mediaMime,
        webUrl = item.webUrl,
        artworkUrl = item.artworkUrl,
        state = state,
        progressSeconds = progress,
        inFeed = inFeed,
        contentHash = FeedMerge.contentHash(item.content),
        hasEvents = events,
        inPlaylist = inPlaylist,
    )

    /** Feature 006 T013 (research R5): an untouched episode in a live playlist stays when the feed drops it. */
    @Test
    fun anEpisodeInAPlaylistIsKeptWhenTheFeedDropsIt() {
        val keep = item("k", 100)
        val listed = item("l", 90)
        val untouched = item("u", 80)
        val plan =
            merge(
                listOf(keep),
                stored = listOf(stored(keep, 0), stored(listed, 1, inPlaylist = true), stored(untouched, 2)),
            )
        assertEquals(listOf("id-u"), plan.deletes)
        assertEquals(listOf("id-l"), plan.notInFeed)
    }

    private fun merge(
        items: List<ParsedItem>,
        stored: List<FeedMerge.StoredEpisode> = emptyList(),
        firstFill: Boolean = stored.isEmpty(),
        olderNotKept: Boolean = false,
        limit: Int = FeedMerge.EPISODES_MAX,
        partial: Boolean = false,
    ) = FeedMerge.plan(
        stored = stored,
        items = items,
        partial = partial,
        firstFill = firstFill,
        wasOlderNotKept = olderNotKept,
        limit = limit,
        newId = { "new-${ids++}" },
    )

    @Test
    fun firstFillMarksOnlyTheNewestNew() {
        val plan = merge(listOf(item("a", 100), item("b", 300), item("c", 200)))
        assertEquals(listOf("a", "b", "c"), plan.inserts.map { it.item.key }, "feed order kept")
        assertEquals(listOf("b"), plan.inserts.filter { it.isNew }.map { it.item.key })
        assertEquals(listOf(0L, 1L, 2L), plan.inserts.map { it.feedOrder })
    }

    @Test
    fun firstFillWithUndatedItemsMarksTheFirstInTheFeed() {
        val plan = merge(listOf(item("x"), item("y")))
        assertEquals(listOf("x"), plan.inserts.filter { it.isNew }.map { it.item.key })
    }

    @Test
    fun laterInsertsAreNew() {
        val a = item("a", 100)
        val plan = merge(listOf(item("n", 200), a), stored = listOf(stored(a, 0)))
        assertEquals(listOf("n"), plan.inserts.map { it.item.key })
        assertTrue(plan.inserts.single().isNew)
        assertEquals(listOf(FeedMerge.Reorder("id-a", 1)), plan.reorders)
        assertTrue(plan.updates.isEmpty())
    }

    @Test
    fun anUnchangedFeedChangesNothing() {
        val a = item("a", 100)
        val b = item("b", 200)
        val plan = merge(listOf(b, a), stored = listOf(stored(b, 0), stored(a, 1)))
        assertTrue(plan.isEmpty, plan.toString())
    }

    @Test
    fun changedEpisodesAreUpdatedKeepingWhatTheUserDid() {
        val a = item("a", 100)
        val changed = item("a", 150, title = "Renamed", duration = 900, content = "<p>longer content</p>")
        val plan =
            merge(listOf(changed), stored = listOf(stored(a, 0, state = "in_progress", progress = 30, events = true)))
        val update = plan.updates.single()
        assertEquals("id-a", update.id)
        assertEquals("Renamed", update.item.title)
        assertEquals(600L, update.item.durationSeconds, "a used episode keeps the length the player measured")
        assertTrue(plan.inserts.isEmpty() && plan.deletes.isEmpty())
    }

    @Test
    fun anUnusedEpisodeTakesTheNewLength() {
        val a = item("a", 100)
        val plan = merge(listOf(item("a", 100, duration = 900)), stored = listOf(stored(a, 0)))
        assertEquals(
            900L,
            plan.updates
                .single()
                .item.durationSeconds,
        )
    }

    /** Stage 1 review: a correction that keeps the length ("teh" to "the") is still an edit. */
    @Test
    fun contentEditedToTheSameLengthCountsAsAChange() {
        val a = item("a", 100, content = "<p>teh post</p>")
        val plan = merge(listOf(item("a", 100, content = "<p>the post</p>")), stored = listOf(stored(a, 0)))
        assertEquals(
            "<p>the post</p>",
            plan.updates
                .single()
                .item.content,
        )
    }

    @Test
    fun contentOfADifferentLengthCountsAsAChange() {
        val a = item("a", 100)
        val plan = merge(listOf(item("a", 100, content = "<p>a, edited</p>")), stored = listOf(stored(a, 0)))
        assertEquals(
            "<p>a, edited</p>",
            plan.updates
                .single()
                .item.content,
        )
    }

    @Test
    fun removedEpisodesGoUnlessTheUserUsedThem() {
        val keep = item("k", 300)
        val untouched = item("u", 200)
        val played = item("p", 100)
        val progressed = item("g", 90)
        val withHistory = item("h", 80)
        val finished = item("f", 70)
        val plan =
            merge(
                listOf(keep),
                stored =
                    listOf(
                        stored(keep, 0),
                        stored(untouched, 1),
                        stored(played, 2, state = "in_progress"),
                        stored(progressed, 3, progress = 5),
                        stored(withHistory, 4, events = true),
                        stored(finished, 5, state = "finished"),
                    ),
            )
        assertEquals(listOf("id-u"), plan.deletes)
        assertEquals(listOf("id-p", "id-g", "id-h", "id-f"), plan.notInFeed)
    }

    @Test
    fun aPartialOrEmptyReadRemovesNothing() {
        // T076 review: a feed cut short deleted unplayed seen episodes, which then came back as new.
        val one = item("a", 300)
        val two = item("b", 200)
        val played = item("p", 100)
        val stored = listOf(stored(one, 0), stored(two, 1), stored(played, 2, state = "finished"))
        val partial = merge(listOf(one), stored = stored, partial = true)
        assertTrue(partial.deletes.isEmpty() && partial.notInFeed.isEmpty(), partial.toString())
        val empty = merge(emptyList(), stored = stored)
        assertTrue(empty.deletes.isEmpty() && empty.notInFeed.isEmpty(), empty.toString())
        assertEquals(listOf("id-b"), merge(listOf(one, played), stored = stored).deletes)
    }

    @Test
    fun anEpisodeAlreadyOutOfTheFeedIsNotMarkedAgain() {
        val keep = item("k", 300)
        val gone = item("p", 100)
        val plan =
            merge(listOf(keep), stored = listOf(stored(keep, 0), stored(gone, 1, state = "finished", inFeed = false)))
        assertTrue(plan.isEmpty, plan.toString())
    }

    @Test
    fun anEpisodeBackInTheFeedIsInItAgain() {
        val back = item("b", 100)
        val plan = merge(listOf(back), stored = listOf(stored(back, 4, state = "finished", inFeed = false)))
        assertEquals(listOf(FeedMerge.Reorder("id-b", 0)), plan.reorders)
    }

    @Test
    fun theLimitKeepsTheNewestAndEveryUsedOlderEpisode() {
        val items = (1..6).map { item("e$it", 1_000L - it) } // e1 newest.
        val usedOld = stored(items[4], 4, state = "finished")
        val untouchedOld = stored(items[5], 5)
        val plan = merge(items, stored = listOf(usedOld, untouchedOld), firstFill = false, limit = 3)
        assertEquals(listOf("e1", "e2", "e3"), plan.inserts.map { it.item.key })
        assertEquals(listOf("id-e6"), plan.deletes, "an untouched episode pushed out goes")
        assertTrue(plan.updates.isEmpty() && plan.notInFeed.isEmpty(), "the used older one stays as it is")
        assertTrue(plan.olderNotKept)
    }

    @Test
    fun theLimitUsesDisplayOrderNotFeedOrder() {
        val items = listOf(item("old", 1), item("undated"), item("new", 9), item("mid", 5))
        val plan = merge(items, limit = 2)
        assertEquals(setOf("new", "mid"), plan.inserts.map { it.item.key }.toSet())
        assertTrue(plan.olderNotKept)
        assertEquals(listOf("new"), plan.inserts.filter { it.isNew }.map { it.item.key })
    }

    @Test
    fun olderNotKeptStaysOnceSet() {
        assertTrue(merge(listOf(item("a", 1)), olderNotKept = true).olderNotKept)
        assertFalse(merge(listOf(item("a", 1))).olderNotKept)
    }

    @Test
    fun aThousandEpisodeShowIsMergedQuickly() {
        val items = (1..1_500).map { item("e$it", 10_000L - it) }
        val stored = items.take(1_000).mapIndexed { i, item -> stored(item, i) }
        val plan = merge(items, stored = stored)
        assertTrue(plan.isEmpty, "nothing beyond the limit is inserted")
        assertTrue(plan.olderNotKept)
    }
}
