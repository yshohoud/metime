package app.metime.core.playlists

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.feed.NewItem
import app.metime.core.library.model.ItemKind
import app.metime.core.shows.AddResult
import app.metime.core.shows.Episode
import app.metime.core.shows.FeedCheckOutcome
import app.metime.core.shows.ShowsTestSupport
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * A started core and quick ways to make what playlists hold (Constitution IX: tests make their data).
 * Everything is made the way the app makes it: items through [AppCore.items], shows by following a
 * feed this support serves through the app's own feed checks.
 */
internal class PlaylistTestSupport(
    val platform: TestPlatformServices = TestPlatformServices(),
) {
    val core = AppCore(platform.services)

    /** The feeds served, by address; any other address answers 404. */
    private val feeds = mutableMapOf<String, ByteArray>()

    suspend fun start(): PlaylistTestSupport = also { assertIs<StartupState.Ready>(core.start()) }

    fun repository(): PlaylistsRepository = PlaylistsRepository(core.connection) { now() }

    fun now(): Long = platform.clock.now().toEpochMilliseconds()

    /** A Library item, saved as the app saves it; YouTube videos by default (they play in the embed viewer). */
    suspend fun item(
        n: Int,
        kind: ItemKind = ItemKind.Video,
        source: String = "youtube",
        url: String = "https://www.youtube.com/watch?v=abcdefghi${n.toString().padStart(2, '0')}",
        durationSeconds: Long? = 600L + n,
        finished: Boolean = false,
    ): String {
        val id = core.items.add(NewItem(kind, source, url, "Sample item $n", null, durationSeconds))
        if (finished) assertEquals(app.metime.core.feed.ChangeResult.Changed, core.items.markFinished(id))
        return id
    }

    /**
     * A show "Show [n]" followed through its feed, with [episodes] episodes "Episode 1"… (audio files,
     * or posts without a file when [media] is null), in feed order and undated, so they list in that
     * order. [newerPosts] posts without a file come first, so a show with fewer playable episodes
     * than its newest twenty reads as a blog. Returns the show's item id and the episodes' ids.
     */
    suspend fun show(
        n: Int,
        episodes: Int,
        media: String? = "audio",
        newerPosts: Int = 0,
    ): Pair<String, List<String>> {
        serveShow(n, (1..episodes).toList(), media, newerPosts)
        val showId = withFetcher { assertIs<AddResult.Added>(core.shows.add(feedUrl(n))).itemId }
        val byTitle = episodesOf(showId).associate { it.title to it.id }
        return showId to (1..episodes).map { checkNotNull(byTitle["Episode $it"]) { "Episode $it wasn't stored" } }
    }

    /** The show's feed now lists only [episodes] (by number), and the app checks it, as pull to refresh does. */
    suspend fun refreshShow(
        n: Int,
        showId: String,
        episodes: List<Int>,
        media: String? = "audio",
    ): FeedCheckOutcome {
        serveShow(n, episodes, media, newerPosts = 0)
        val outcomes = Channel<FeedCheckOutcome>(Channel.UNLIMITED)
        return withFetcher(outcomes) {
            core.feedChecks.refresh(showId)
            outcomes.receive()
        }
    }

    /** Every episode of the show, as its screen lists them, page by page. */
    suspend fun episodesOf(showId: String): List<Episode> {
        val all = mutableListOf<Episode>()
        var offset: Int? = 0
        while (offset != null) {
            val page = core.shows.episodes(showId, offset)
            all += page.episodes
            offset = page.nextOffset
        }
        return all
    }

    private fun feedUrl(n: Int) = "https://feeds.example.com/$n.xml"

    private fun serveShow(
        n: Int,
        episodes: List<Int>,
        media: String?,
        newerPosts: Int,
    ) {
        val posts = (1..newerPosts).map { p -> rssItem("post-$p", "Post $p", "https://example.com/$n/post-$p", null) }
        val items =
            episodes.map { e ->
                val enclosure =
                    when (media) {
                        null -> null
                        "video" -> enclosure("https://media.example.com/$n/$e.mp4", "video/mp4")
                        else -> enclosure("https://media.example.com/$n/$e.mp3", "audio/mpeg")
                    }
                rssItem("key-$e", "Episode $e", "https://example.com/$n/$e", enclosure)
            }
        feeds[feedUrl(n)] =
            (
                """<?xml version="1.0" encoding="UTF-8"?>""" +
                    """<rss version="2.0" xmlns:itunes="$ITUNES_NAMESPACE"><channel>""" +
                    "<title>Show $n</title><link>https://example.com/$n</link>" +
                    "<description>About show $n</description>" +
                    (posts + items).joinToString("") +
                    "</channel></rss>"
            ).encodeToByteArray()
    }

    private fun enclosure(
        url: String,
        type: String,
    ) = """<enclosure url="$url" length="1" type="$type"/>"""

    private fun rssItem(
        key: String,
        title: String,
        link: String,
        enclosure: String?,
    ) = "<item><title>$title</title><guid isPermaLink=\"false\">$key</guid><link>$link</link>" +
        "<description>About $title</description><itunes:duration>1800</itunes:duration>" +
        enclosure.orEmpty() + "</item>"

    /** Runs [block] with one fetch loop answering the core's feed requests, as each app runs one. */
    private suspend fun <T> withFetcher(
        outcomes: Channel<FeedCheckOutcome>? = null,
        block: suspend () -> T,
    ): T =
        coroutineScope {
            val loop =
                launch {
                    while (true) {
                        var fetch = core.feedChecks.next() ?: break
                        while (true) {
                            val answer =
                                feeds[fetch.url]?.let { ShowsTestSupport.body(fetch.url, it) }
                                    ?: ShowsTestSupport.body(fetch.url, ByteArray(0), status = 404)
                            val outcome = core.feedChecks.complete(fetch, answer)
                            outcomes?.send(outcome)
                            fetch = outcome.next ?: break
                        }
                    }
                }
            try {
                block()
            } finally {
                loop.cancel()
            }
        }

    fun close() = core.close()

    private companion object {
        const val ITUNES_NAMESPACE = "http://www.itunes.com/dtds/podcast-1.0.dtd"
    }
}
