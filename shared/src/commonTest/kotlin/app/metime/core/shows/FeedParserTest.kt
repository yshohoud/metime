package app.metime.core.shows

import app.metime.core.fakes.testResource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T007 (contracts/feed-format.md): every rule of the format contract, on hand-made fixtures. */
class FeedParserTest {
    private fun feed(
        name: String,
        url: String = "https://slow.example.com/feed.xml",
    ): ParsedFeed = assertIs<FeedParser.Result.Feed>(FeedParser.read(testResource("feeds/$name"), url)).feed

    @Test
    fun rssShowFields() {
        val feed = feed("cases/rss-podcast.xml")
        assertEquals(ShowType.PODCAST, feed.type)
        assertEquals("Slow Mornings", feed.title)
        assertEquals("Ada & Grace", feed.author, "itunes:author first, references decoded")
        assertEquals("<p>A show about <b>slow</b> mornings.</p>", feed.description, "itunes:summary, sanitised")
        assertEquals("https://slow.example.com/", feed.webUrl)
        assertEquals("https://slow.example.com/art.jpg", feed.artworkUrl, "itunes:image, http upgraded")
        assertNull(feed.newFeedUrl)
    }

    @Test
    fun rssItemFields() {
        val items = feed("cases/rss-podcast.xml").items
        assertEquals(5, items.size)
        val three = items[0]
        assertEquals("slow-3", three.key, "guid first")
        assertEquals("Episode 3: Coffee & quiet", three.title)
        assertEquals(1_764_741_600_000L, three.publishedAt)
        assertEquals(3_723L, three.durationSeconds)
        assertEquals("https://cdn.example.com/slow-3.mp3", three.mediaUrl)
        assertEquals(MediaKind.AUDIO, three.mediaKind)
        assertEquals("audio/mpeg", three.mediaMime)
        assertEquals("https://slow.example.com/3", three.webUrl)
        assertEquals("https://cdn.example.com/ep3.jpg", three.artworkUrl)
        assertTrue(three.contentIsFull)
        assertEquals("Short summary of three.", three.summary, "description, not content, for the summary")
        val content = assertNotNull(three.content)
        assertTrue("<a href=\"https://example.com/link\">link</a>" in content)
        assertFalse("javascript" in content)
        assertTrue("<img src=\"https://cdn.example.com/pic.jpg\" alt=\"A cup\">" in content, content)
        assertTrue("<a href=\"https://www.youtube.com/embed/abc\">" in content, "iframe became a link")
        assertFalse("onerror" in content)
    }

    @Test
    fun keyFallsBackToEnclosureThenLinkThenHash() {
        val items = feed("cases/rss-podcast.xml").items
        assertEquals("https://cdn.example.com/slow-2.m4a?x=1", items[1].key)
        assertEquals("https://cdn.example.com/slow-1-high.mp3", items[2].key, "the largest media:content audio")
        assertEquals("https://slow.example.com/bonus", items[3].key)
        assertEquals("https://cdn.example.com/doc.pdf", items[4].key, "any enclosure, playable or not")
        val bare =
            "<rss><channel><item><title>No id</title>" +
                "<pubDate>Mon, 01 Dec 2025 00:00:00 GMT</pubDate></item></channel></rss>"
        val hashed =
            (
                FeedParser.read(
                    bare.encodeToByteArray(),
                    "https://a.example/",
                ) as FeedParser.Result.Feed
            ).feed.items
        assertTrue(hashed.single().key.startsWith("hash:"))
        assertEquals(69, hashed.single().key.length)
        val long = "<rss><channel><item><guid>${"x".repeat(1_001)}</guid></item></channel></rss>"
        val cut = (FeedParser.read(long.encodeToByteArray(), "https://a.example/") as FeedParser.Result.Feed).feed.items
        assertEquals(69, cut.single().key.length, "a key over 1,000 characters is hashed")
    }

    @Test
    fun playableMediaRules() {
        val items = feed("cases/rss-podcast.xml").items
        assertEquals(MediaKind.AUDIO, items[1].mediaKind, "octet-stream falls back to the extension")
        assertEquals("https://slow.example.com/bonus", items[3].webUrl, "a permalink guid is the web page")
        assertNull(items[3].mediaUrl)
        assertEquals(MediaKind.OTHER, items[4].mediaKind, "a PDF isn't playable")
        assertEquals("An item with neither title nor id.", items[4].title, "the text stands in for a title")
    }

    @Test
    fun datesAndDurationsInSloppyForms() {
        val items = feed("cases/rss-podcast.xml").items
        assertEquals(1_764_568_800_000L, items[1].publishedAt, "two-digit year, no seconds")
        assertEquals(2_700L, items[1].durationSeconds)
        assertEquals(1_764_414_000_000L, items[2].publishedAt, "EST")
        assertEquals(2_730L, items[2].durationSeconds)
        assertNull(items[3].publishedAt)
        val sloppy = feed("cases/sloppy.xml").items
        assertEquals(1_764_695_100_000L, sloppy[0].publishedAt, "single-digit hour, PST")
        assertEquals(90L, sloppy[0].durationSeconds)
        assertEquals(1_764_646_500_000L, sloppy[1].publishedAt, "no day name, +0530")
        assertNull(sloppy[2].publishedAt)
        assertNull(sloppy[2].durationSeconds)
    }

    @Test
    fun htmlEntitiesAndBareAmpersands() {
        val feed = feed("cases/sloppy.xml")
        assertEquals("AT&T © News Show &unknown;", feed.title)
        assertEquals("It’s here … — ’", feed.items[0].title)
    }

    @Test
    fun atomShowAndEntries() {
        val feed = feed("cases/atom-blog.xml", "https://notes.example.org/atom.xml")
        assertEquals("Notes & Things", feed.title)
        assertEquals("Lin", feed.author)
        assertEquals("Writing about &lt;things&gt;", feed.description, "a text construct stays text")
        assertEquals("https://notes.example.org/", feed.webUrl)
        assertEquals("https://notes.example.org/logo.png", feed.artworkUrl, "relative logo resolved")
        assertEquals(ShowType.PODCAST, feed.type, "a playable video enclosure makes a podcast")
        val (second, first, video) = feed.items
        assertEquals("tag:notes.example.org,2025:2", second.key)
        assertEquals("https://notes.example.org/posts/2", second.webUrl)
        assertEquals(1_764_660_600_000L, second.publishedAt, "published over updated, fraction and offset")
        assertEquals(
            "<p>Hello <em>world</em> &amp; friends.</p>" +
                "<p><img src=\"https://notes.example.org/img/a.png\" alt=\"a\"></p>",
            second.content,
        )
        assertEquals("Hello world summary", second.summary)
        assertEquals("First <post>", first.title)
        assertEquals(1_764_460_800_000L, first.publishedAt, "a bare date is midnight UTC")
        assertEquals("<p>Only a summary here.</p>", first.content)
        assertFalse(first.contentIsFull)
        assertEquals(MediaKind.VIDEO, video.mediaKind)
        assertEquals("Plain &lt;b&gt; text", video.content)
    }

    @Test
    fun blogWithoutMediaIsABlog() {
        val feed = feed("cases/sloppy.xml")
        assertEquals(ShowType.BLOG, feed.type)
    }

    @Test
    fun htmlPageGivesTheFeedsItAnnounces() {
        val page =
            assertIs<FeedParser.Result.Page>(
                FeedParser.read(testResource("feeds/cases/page-with-feeds.html"), "https://blog.example.com/about"),
            )
        assertEquals(
            listOf(
                FoundFeed("Posts & more", "https://blog.example.com/feed.xml"),
                FoundFeed(null, "https://blog.example.com/atom.xml"),
            ),
            page.feeds,
        )
    }

    @Test
    fun truncatedXmlKeepsTheCompleteItems() {
        val feed = feed("cases/truncated.xml")
        assertEquals(listOf("1", "2", "3"), feed.items.map { it.key })
        assertEquals("Cut short", feed.title)
    }

    @Test
    fun somethingElseIsNotAFeed() {
        assertEquals(
            FeedParser.Result.NotAFeed,
            FeedParser.read(testResource("feeds/cases/not-a-feed.json"), "https://a.example/"),
        )
        assertEquals(FeedParser.Result.NotAFeed, FeedParser.read(ByteArray(0), "https://a.example/"))
        assertEquals(
            FeedParser.Result.NotAFeed,
            FeedParser.read("<rss><chan".encodeToByteArray(), "https://a.example/"),
        )
    }

    @Test
    fun encodings() {
        val text = "<?xml version=\"1.0\" encoding=\"ISO-8859-1\"?><rss><channel><title>Café</title></channel></rss>"
        val latin1 = ByteArray(text.length) { text[it].code.toByte() }
        assertEquals("Café", (FeedParser.read(latin1, "https://a.example/") as FeedParser.Result.Feed).feed.title)
        val cp =
            "<?xml version=\"1.0\" encoding=\"windows-1252\"?>" +
                "<rss><channel><title>It\u0092s</title></channel></rss>"
        val cp1252 = ByteArray(cp.length) { cp[it].code.toByte() }
        assertEquals("It’s", (FeedParser.read(cp1252, "https://a.example/") as FeedParser.Result.Feed).feed.title)
        val utf16 = "<rss><channel><title>Ünï</title></channel></rss>"
        val le =
            byteArrayOf(0xFF.toByte(), 0xFE.toByte()) +
                ByteArray(utf16.length * 2) {
                    val c = utf16[it / 2].code
                    (if (it % 2 == 0) c and 0xFF else c shr 8).toByte()
                }
        assertEquals("Ünï", (FeedParser.read(le, "https://a.example/") as FeedParser.Result.Feed).feed.title)
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + utf16.encodeToByteArray()
        assertEquals("Ünï", (FeedParser.read(bom, "https://a.example/") as FeedParser.Result.Feed).feed.title)
    }

    @Test
    fun rss1Feed() {
        val feed = feed("real/slashdot-rdf.xml", "https://rss.slashdot.org/Slashdot/slashdotMain")
        assertNotNull(feed.title)
        assertTrue(feed.items.isNotEmpty())
        assertTrue(feed.items.all { it.webUrl != null })
        assertEquals(ShowType.BLOG, feed.type)
    }

    @Test
    fun movedFeedAndDuplicateKeys() {
        val xml =
            """<rss xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd"><channel><title>T</title>
            <itunes:new-feed-url>http://new.example.com/feed</itunes:new-feed-url>
            <item><guid>a</guid><title>First</title></item><item><guid>a</guid><title>Again</title></item>
            </channel></rss>"""
        val feed = (FeedParser.read(xml.encodeToByteArray(), "https://a.example/") as FeedParser.Result.Feed).feed
        assertEquals("https://new.example.com/feed", feed.newFeedUrl)
        assertEquals(listOf("First"), feed.items.map { it.title }, "the first of a repeated key wins")
    }

    @Test
    fun oversizedInputIsRefused() {
        assertEquals(
            FeedParser.Result.TooLarge,
            FeedParser.read(ByteArray(FeedParser.MAX_BYTES.toInt() + 1), "https://a.example/"),
        )
    }

    /** T074: a feed's pictures never point at the user's own network. */
    @Test
    fun picturesOnPrivateHostsAreDropped() {
        assertEquals("https://cdn.example.com/a.jpg", FeedUrls.picture("http://cdn.example.com/a.jpg", null))
        listOf("https://192.168.0.2/a.jpg", "https://nas.local/a.jpg", "http://127.0.0.1/a.jpg", "https://[::1]/a.jpg")
            .forEach { assertNull(FeedUrls.picture(it, null), it) }
    }
}
