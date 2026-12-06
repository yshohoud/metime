package app.metime.core.shows

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T011 (data-model.md Validation): addresses, dates, lengths and titles. */
class ShowsValidationTest {
    @Test
    fun addressesResolveAndUpgrade() {
        val base = "https://site.example:8443/a/b/feed.xml?x=1"
        assertEquals("https://site.example:8443/a/b/c.mp3", FeedUrls.resolve("c.mp3", base))
        assertEquals("https://site.example:8443/c.mp3", FeedUrls.resolve("/c.mp3", base))
        assertEquals("https://cdn.example/c.mp3", FeedUrls.resolve("//cdn.example/c.mp3", base))
        assertEquals("https://site.example:8443/a/b/feed.xml?y", FeedUrls.resolve("?y", base))
        assertNull(FeedUrls.resolve("c.mp3", null))
        assertEquals("https://a.example/x?q=1", FeedUrls.https("http://a.example/x?q=1"))
        assertEquals("https://a.example", FeedUrls.https("http://a.example:80"))
        assertEquals("https://a.example:8080/x", FeedUrls.https("http://a.example:8080/x"))
        assertNull(FeedUrls.https("ftp://a.example/x"))
        assertNull(FeedUrls.https("https://u:p@a.example/x"), "no user or password in a stored address")
        assertNull(FeedUrls.secure("https://a.example/" + "x".repeat(2_048), null), "2,048 at most")
        assertEquals("http://a.example/page", FeedUrls.web("http://a.example/page", null), "web pages may stay http")
        assertNull(FeedUrls.web("mailto:a@b.c", null))
        assertTrue(FeedUrls.isWeb("https://[::1]/x"))
        assertFalse(FeedUrls.isWeb("https:///nohost"))
    }

    @Test
    fun rfc822Variants() {
        val expected = 1_136_214_245_000L // 2006-01-02T15:04:05Z
        for (text in listOf(
            "Mon, 02 Jan 2006 15:04:05 GMT",
            "Mon, 02 Jan 2006 15:04:05 +0000",
            "02 Jan 2006 15:04:05 Z",
            "Mon,02 Jan 2006 15:04:05 UT",
            "Monday, 2 January 2006 15:04:05 UTC",
            "Mon, 02 Jan 06 15:04:05 GMT",
            "Mon, 02 Jan 2006 08:04:05 -0700",
            "Mon, 02 Jan 2006 10:04:05 EST",
            "Jan 02 2006 15:04:05 GMT",
            "Mon, 02 Jan 2006 15:04:05",
        )) {
            assertEquals(expected, FeedDates.parse(text), text)
        }
        assertEquals(expected - 5_000, FeedDates.parse("Mon, 02 Jan 2006 15:04 GMT"))
    }

    @Test
    fun rfc3339Variants() {
        val expected = 1_136_214_245_000L
        for (text in listOf(
            "2006-01-02T15:04:05Z",
            "2006-01-02T15:04:05.999Z",
            "2006-01-02T17:04:05+02:00",
            "2006-01-02T15:04:05+0000",
            "2006-01-02 15:04:05Z",
            "2006-01-02t15:04:05z".replace('z', 'Z'),
        )) {
            assertEquals(expected, FeedDates.parse(text), text)
        }
        assertEquals(1_136_160_000_000L, FeedDates.parse("2006-01-02"))
    }

    @Test
    fun badDatesAreNull() {
        for (text in listOf(
            null,
            "",
            "soon",
            "31 Feb 2006 00:00 GMT",
            "2006-13-01",
            "Mon, 02 Foo 2006",
            "2006-01-02T25:00:00Z",
            "1 Jan 1066 00:00 GMT",
        )) {
            assertNull(FeedDates.parse(text), "$text")
        }
    }

    @Test
    fun isoDateRoundTrips() {
        assertEquals("2006-01-02", FeedDates.isoDate(1_136_214_245_000L))
        assertEquals("2024-02-29", FeedDates.isoDate(FeedDates.parse("2024-02-29")!!))
        assertEquals("1969-12-31", FeedDates.isoDate(-1L))
    }

    @Test
    fun durations() {
        assertEquals(3_600L, FeedDates.duration("3600"))
        assertEquals(3_600L, FeedDates.duration("3600.7"))
        assertEquals(2_730L, FeedDates.duration("45:30"))
        assertEquals(3_723L, FeedDates.duration("01:02:03"))
        assertEquals(604_800L, FeedDates.duration("168:00:00"))
        for (bad in listOf(null, "", "0", "-5", "1:75", "1:2:3:4", "604801", "abc", "12 min")) {
            assertNull(FeedDates.duration(bad), "$bad")
        }
    }

    @Test
    fun titlesAndAuthorsAreCapped() {
        assertEquals(500, FeedParser.title("t".repeat(900))!!.length)
        assertEquals(300, FeedParser.author("a".repeat(900))!!.length)
        assertEquals("A B", FeedParser.title("  A\n\t B "))
        assertNull(FeedParser.title("   "))
    }

    @Test
    fun anUntitledItemUsesItsDateWhenItHasNoText() {
        val xml =
            "<rss><channel><item><guid>1</guid><pubDate>Mon, 02 Jan 2006 15:04:05 GMT</pubDate></item>" +
                "<item><guid>2</guid></item></channel></rss>"
        val items =
            (
                FeedParser.read(
                    xml.encodeToByteArray(),
                    "https://a.example/",
                ) as FeedParser.Result.Feed
            ).feed.items
        assertEquals(listOf("2006-01-02", FeedParser.UNTITLED), items.map { it.title })
    }
}
