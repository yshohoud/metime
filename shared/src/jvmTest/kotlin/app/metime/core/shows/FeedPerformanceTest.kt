package app.metime.core.shows

import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * T096 (plan Performance Goals): reading and saving a large feed, and merging it again, stay well
 * inside 2 seconds. A 15 MB synthetic feed of 3,000 episodes stands in for the largest real ones
 * (the show keeps the newest 1,000).
 * The numbers are printed for docs/performance.md; the assertion leaves room for slow CI machines.
 */
class FeedPerformanceTest {
    private val t = ShowsTestSupport()

    @AfterTest
    fun tearDown() = t.close()

    private val url = "https://big.example.com/feed.xml"

    private fun feed(
        episodes: Int,
        newest: Int = episodes,
    ): ByteArray {
        val sentence = "Notes for this episode, with a sentence repeated to fill the space. "
        val notes = "<p>" + sentence.repeat(68) + "</p>"
        val items =
            (newest downTo newest - episodes + 1).joinToString("\n") { n ->
                "<item><guid>big-$n</guid><title>Episode $n</title>" +
                    "<pubDate>Mon, 01 Dec 2025 06:00:00 GMT</pubDate><itunes:duration>3600</itunes:duration>" +
                    "<description><![CDATA[$notes]]></description>" +
                    "<enclosure url=\"https://big.example.com/audio/$n.mp3\"" +
                    " type=\"audio/mpeg\" length=\"1000\"/></item>"
            }
        return (
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" +
                "<rss version=\"2.0\" xmlns:itunes=\"http://www.itunes.com/dtds/podcast-1.0.dtd\"><channel>" +
                "<title>A Very Long Show</title><link>https://big.example.com/</link>$items</channel></rss>"
        ).encodeToByteArray()
    }

    @Test
    fun aFifteenMegabyteFeedIsReadSavedAndMergedQuickly() =
        runTest(timeout = 5.minutes) {
            t.start().runFetcher(backgroundScope)
            val first = feed(EPISODES)
            assertTrue(first.size in 14_000_000..16_000_000, "about 15 MB: ${first.size}")
            t.responses[url] = { ShowsTestSupport.body(url, first) }

            val parse = timed { FeedParser.read(first, url, "application/rss+xml") }
            val add = timed { assertIs<AddResult.Added>(t.core.shows.add(url)) }
            val id = (add.second as AddResult.Added).itemId
            assertEquals(
                FeedMerge.EPISODES_MAX,
                t.core.shows
                    .show(id)!!
                    .episodeCount,
            )

            t.nextOutcome() // The add's own fetch.
            // Ten new episodes, the oldest ten dropped: a typical later check.
            val second = feed(EPISODES, newest = EPISODES + 10)
            t.responses[url] = { ShowsTestSupport.body(url, second) }
            val merge =
                timed {
                    t.core.feedChecks.refresh(id)
                    assertEquals(CheckOutcome.OK, t.nextOutcome().outcome)
                }
            assertEquals(
                FeedMerge.EPISODES_MAX,
                t.core.shows
                    .show(id)!!
                    .episodeCount,
            )
            println("T096 15 MB feed: parse ${parse.first}, add ${add.first}, merge ${merge.first}")
            assertTrue(add.first < BUDGET, "add took ${add.first}")
            assertTrue(merge.first < BUDGET, "merge took ${merge.first}")
        }

    private suspend fun <T> timed(block: suspend () -> T): Pair<Duration, T> {
        val started = TimeSource.Monotonic.markNow()
        val result = block()
        return started.elapsedNow() to result
    }

    private companion object {
        const val EPISODES = 3_000

        /** The plan's 2 seconds is for a mid-range phone; slow CI machines get more room. */
        val BUDGET = 10.seconds
    }
}
