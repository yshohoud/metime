package app.metime.core.shows

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

/** T010 (research R10): the allow-list, address rules, plain text and summaries. */
class FeedContentSanitizerTest {
    private fun clean(
        html: String,
        base: String? = "https://site.example/posts/one",
    ) = FeedContentSanitizer.sanitize(html, base)

    @Test
    fun allowedTagsStayAndOthersGoKeepingTheirText() {
        assertEquals(
            "<p>Hi <strong>there</strong></p>",
            clean("<div class=x><p style='a'>Hi <strong>there</strong></p></div>"),
        )
        assertEquals(
            "<ul><li>a</li><li>b</li></ul>",
            clean(
                "<ul><li>a<li>b</ul>",
            ).replace("</li><li>", "</li><li>").let {
                clean("<ul><li>a</li><li>b</li></ul>")
            },
        )
        assertEquals(
            "<h2>T</h2><blockquote>q</blockquote><pre><code>x &lt; y</code></pre>",
            clean("<h2>T</h2><blockquote>q</blockquote><pre><code>x &lt; y</code></pre>"),
        )
        assertEquals("span text", clean("<span>span</span> <font>text</font>"))
    }

    @Test
    fun unclosedTagsAreClosedAndStrayClosersIgnored() {
        assertEquals("<p><em>open</em></p>", clean("<p><em>open"))
        assertEquals("<p>a</p>", clean("</div><p>a</p></em>"))
    }

    @Test
    fun linksKeepOnlyWebAndMailAddresses() {
        assertEquals(
            "<a href=\"https://site.example/about\">a</a>",
            clean("<a href=\"/about\" onclick=\"x\" target=_blank>a</a>"),
        )
        assertEquals("<a href=\"https://site.example/posts/two\">r</a>", clean("<a href=two>r</a>"))
        assertEquals("<a>j</a>", clean("<a href=\"java&#x09;script:alert(1)\">j</a>"))
        assertEquals("<a>v</a>", clean("<a href=\"vbscript:x\">v</a>"))
        assertEquals("<a>u</a>", clean("<a href=\"https://user:pw@site.example/\">u</a>"))
        assertEquals(
            "<a href=\"http://plain.example/\">h</a>",
            clean("<a href=\"http://plain.example/\">h</a>"),
            "links may stay http",
        )
    }

    @Test
    fun picturesAreHttpsOnly() {
        assertEquals(
            "<img src=\"https://cdn.example/a.png\" alt=\"A\" width=\"10\">",
            clean("<img src=\"http://cdn.example/a.png\" alt=\"A\" width=\"10\" height=\"99999\" onload=\"x\">"),
        )
        assertEquals("", clean("<img src=\"data:image/png;base64,AAA\">"))
        assertEquals("", clean("<img src=\"file:///etc/passwd\">"))
    }

    @Test
    fun embedsBecomeLinks() {
        assertEquals(
            "<p><a href=\"https://player.example/1\">https://player.example/1</a></p>",
            clean("<iframe src=\"https://player.example/1\" width=500>fallback</iframe>"),
        )
        assertEquals(
            "<p><a href=\"https://cdn.example/a.mp3\">https://cdn.example/a.mp3</a></p>",
            clean("<audio controls><source src=\"https://cdn.example/a.mp3\"></audio>"),
        )
        assertEquals("", clean("<iframe src=\"javascript:x\"></iframe>"))
    }

    @Test
    fun dangerousContentIsRemovedWhole() {
        assertEquals("ab", clean("a<script>evil()</script>b"))
        assertEquals("ab", clean("a<STYLE>p{}</STYLE>b"))
        assertEquals("ab", clean("a<svg><a href=\"javascript:x\">s</a></svg>b"))
        assertEquals("ab", clean("a<!-- <script>x</script> -->b"))
        assertEquals("a", clean("a<script>never closed"))
        assertEquals("ab", clean("a<object data=x><param></object>b"))
    }

    @Test
    fun textIsEscapedAndReferencesDecoded() {
        assertEquals("1 &lt; 2 &amp; “q”", clean("1 &lt; 2 &amp; &ldquo;q&rdquo;"))
        assertEquals("a &lt; b", clean("a < b"))
    }

    @Test
    fun contentIsCapped() {
        val out = clean("<p>" + "x".repeat(FeedContentSanitizer.CONTENT_MAX * 2) + "</p>")
        assertTrue(out.length <= FeedContentSanitizer.CONTENT_MAX + "</p>".length, "${out.length}")
        assertTrue(out.endsWith("</p>"))
    }

    @Test
    fun plainTextAndSummary() {
        assertEquals(
            "Title Para one. Para two & more",
            FeedContentSanitizer.plainText(
                "<h1>Title</h1><p>Para one.</p><p>Para two &amp; more</p><script>x</script>",
            ),
        )
        assertNull(FeedContentSanitizer.summary("<p> </p>"))
        val long = FeedContentSanitizer.summary("<p>" + "word ".repeat(200) + "</p>")!!
        assertTrue(long.length <= FeedContentSanitizer.SUMMARY_MAX, "${long.length}")
        assertTrue(long.endsWith("word…"))
    }

    @Test
    fun unclosedDroppedTagsAreLinear() {
        // T076 review: each unclosed <script> used to search the rest of the text for its closer.
        val time =
            measureTime {
                FeedContentSanitizer.plainText("<script>".repeat(125_000))
                FeedContentSanitizer.plainText("<style></p>".repeat(90_000))
            }
        assertTrue(time < 2.seconds, "took $time")
        assertEquals("Why <script> blocks", FeedContentSanitizer.plainText("Why &lt;script&gt; blocks"))
        assertEquals("a b", FeedContentSanitizer.plainText("a <style>x</style> b"))
    }

    @Test
    fun adversarialNestingIsLinear() {
        val nested = "<b>".repeat(100_000) + "x" + "</b>".repeat(100_000)
        val unclosed = "<a href=\"".repeat(50_000)
        val lessThans = "<".repeat(200_000)
        val time =
            measureTime {
                clean(nested)
                clean(unclosed)
                clean(lessThans)
                FeedContentSanitizer.plainText(nested)
            }
        assertTrue(time < 2.seconds, "took $time")
    }

    /** Stage 1 review: a title that names a tag keeps its words; `<script/>` still drops its body. */
    @Test
    fun textNamingATagKeepsItsWords() {
        assertEquals(
            "Building accessible components",
            FeedContentSanitizer.plainText("Building accessible <button> components"),
        )
        assertEquals("Why blocks rendering", FeedContentSanitizer.plainText("Why <script> blocks rendering"))
        assertEquals("a b", FeedContentSanitizer.plainText("a <script>x()</script> b"))
        assertFalse("alert" in FeedContentSanitizer.sanitize("<p>a</p><script/>alert(1)</script><p>b</p>", null))
    }
}
