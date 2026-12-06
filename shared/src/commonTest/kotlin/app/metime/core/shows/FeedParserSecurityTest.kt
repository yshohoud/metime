package app.metime.core.shows

import app.metime.core.fakes.testResource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

/** T008 (Constitution X): hostile feeds parse without entities or DTDs, quickly, with fields capped. */
class FeedParserSecurityTest {
    private fun feed(bytes: ByteArray): ParsedFeed =
        assertIs<FeedParser.Result.Feed>(FeedParser.read(bytes, "https://evil.example/feed")).feed

    @Test
    fun externalEntitiesAreNeverResolved() {
        val feed = feed(testResource("feeds/hostile/xxe.xml"))
        val everything =
            listOf(feed.title, feed.description) + feed.items.flatMap { listOf(it.title, it.summary, it.content) }
        assertTrue(everything.none { it != null && ("root:" in it || "attacker" in it) }, everything.toString())
        assertEquals("XXE &xxe; &remote;", feed.title, "an undeclared name stays text")
    }

    @Test
    fun billionLaughsDoesNotExpand() {
        val time = measureTime { feed(testResource("feeds/hostile/billion-laughs.xml")) }
        val feed = feed(testResource("feeds/hostile/billion-laughs.xml"))
        assertEquals("Laughs &lol9;", feed.title)
        assertTrue(time < 2.seconds, "took $time")
    }

    /** Stage 1 review: a `<![CDATA[` or `<!--` inside a processing instruction must not hide a DOCTYPE. */
    @Test
    fun aDoctypeHiddenBehindAProcessingInstructionIsNeverExpanded() {
        for (name in listOf("billion-laughs-pi-cdata.xml", "billion-laughs-pi-comment.xml")) {
            var result: FeedParser.Result? = null
            val time =
                measureTime {
                    result =
                        FeedParser.read(testResource("feeds/hostile/$name"), "https://x.example/f", null)
                }
            assertTrue(time.inWholeSeconds < 2, "$name took $time")
            val title = (result as? FeedParser.Result.Feed)?.feed?.title
            assertTrue(title == null || "lol" !in title, "$name expanded: ${title?.take(20)}")
        }
    }

    @Test
    fun scriptsAndBadLinksAreRemoved() {
        val feed = feed(testResource("feeds/hostile/script-content.xml"))
        assertEquals(null, feed.webUrl, "a javascript: channel link is dropped")
        val item = feed.items.single()
        assertEquals("Post", item.title, "script text never reaches a title")
        assertEquals(null, item.webUrl)
        val content = item.content!!
        for (bad in listOf(
            "script",
            "pwned",
            "onclick",
            "style",
            "svg",
            "onload",
            "javascript",
            "JaVaScRiPt",
            "data:",
            "form",
            "evil.example\"><input",
            "object",
            "comment",
            "<iframe",
        )) {
            assertFalse(bad in content, "$bad in $content")
        }
        assertTrue("<a href=\"mailto:a@b.c\">m</a>" in content)
        assertTrue("<a href=\"https://evil.example/frame\">" in content, "an iframe becomes a plain link")
        assertTrue("<a href=\"https://cdn.example/v.mp4\">" in content, "a video's source becomes a plain link")
        assertTrue("<table><tr><td>cell</td></tr></table>" in content)
    }

    @Test
    fun aFiftyMegabyteNodeIsRefusedAndAHugeFieldIsCapped() {
        val huge = "<rss><channel><title>${"a".repeat(50 * 1_024 * 1_024)}</title></channel></rss>"
        assertEquals(FeedParser.Result.TooLarge, FeedParser.read(huge.encodeToByteArray(), "https://evil.example/"))
        val big =
            "<rss><channel><title>${"t".repeat(
                10_000,
            )}</title><item><guid>1</guid><title>${"x ".repeat(5_000)}</title>" +
                "<description>${"d ".repeat(
                    5_000,
                )}</description><content:encoded xmlns:content=\"http://purl.org/rss/1.0/modules/content/\">" +
                "<![CDATA[<p>${"c".repeat(3 * 1_024 * 1_024)}</p>]]></content:encoded></item></channel></rss>"
        val time =
            measureTime {
                val feed = feed(big.encodeToByteArray())
                assertEquals(500, feed.title!!.length)
                val item = feed.items.single()
                assertTrue(item.title.length <= 500)
                assertTrue(item.summary!!.length <= FeedContentSanitizer.SUMMARY_MAX)
                assertTrue(item.content!!.length <= FeedContentSanitizer.CONTENT_MAX + 20, "${item.content!!.length}")
            }
        assertTrue(time < 2.seconds, "took $time")
    }

    @Test
    fun countlessElementsAndAttributesAreBounded() {
        // T076 review: a 20 MB feed of empty elements made millions of nodes and ran out of memory.
        val many =
            "<rss><channel><title>Many</title>" + "<x/>".repeat(2_000_000) +
                "<item><guid>1</guid><title>One</title></item></channel></rss>"
        val result = FeedParser.read(many.encodeToByteArray(), "https://evil.example/feed")
        assertTrue(result is FeedParser.Result.Feed || result is FeedParser.Result.NotAFeed, "$result")
        val attributes =
            "<rss><channel><title>Attrs</title><x " + (1..200_000).joinToString(" ") { "a$it=\"\"" } +
                "/><item><guid>1</guid></item></channel></rss>"
        val read = FeedParser.read(attributes.encodeToByteArray(), "https://evil.example/feed")
        assertTrue(read is FeedParser.Result.Feed || read is FeedParser.Result.NotAFeed, "$read")
    }

    @Test
    fun aFeedCutShortIsMarkedPartial() {
        val whole =
            "<rss><channel><title>T</title><item><guid>1</guid></item>" +
                "<item><guid>2</guid></item></channel></rss>"
        assertFalse(feed(whole.encodeToByteArray()).partial)
        val cut = whole.substringBefore("<item><guid>2") + "<item><guid>2</guid><title>Bro"
        assertTrue(feed(cut.encodeToByteArray()).partial)
    }

    @Test
    fun deepNestingIsBounded() {
        val deep =
            "<rss><channel><title>Deep</title><item><guid>1</guid><description>" + "&lt;div&gt;".repeat(20_000) +
                "</description></item>" + "<x>".repeat(5_000) + "</x>".repeat(5_000) + "</channel></rss>"
        val time = measureTime { assertEquals("Deep", feed(deep.encodeToByteArray()).title) }
        assertTrue(time < 2.seconds, "took $time")
    }

    @Test
    fun aFifteenHundredItemPodcastParsesQuickly() {
        val xml =
            buildString {
                append("<rss xmlns:itunes=\"http://www.itunes.com/dtds/podcast-1.0.dtd\"><channel><title>Long</title>")
                for (n in 1..1_500) {
                    append(
                        "<item><guid>ep-$n</guid><title>Episode $n</title>" +
                            "<pubDate>Mon, 01 Dec 2025 00:00:00 GMT</pubDate>",
                    )
                    append("<itunes:duration>${n % 3_600 + 60}</itunes:duration>")
                    append("<enclosure url=\"https://cdn.example.com/$n.mp3\" type=\"audio/mpeg\"/>")
                    append("<description>${"Notes for the episode. ".repeat(20)}</description></item>")
                }
                append("</channel></rss>")
            }
        lateinit var feed: ParsedFeed
        val time = measureTime { feed = feed(xml.encodeToByteArray()) }
        assertEquals(1_500, feed.items.size)
        assertEquals(ShowType.PODCAST, feed.type)
        assertTrue(time < 2.seconds, "took $time")
    }
}
