package app.metime.core.open

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** T039 (research R8, R11): values put into an embed page can't break out of their place. */
class EmbedHtmlTest {
    @Test
    fun jsStringsAreQuotedAndCantCloseTheScript() {
        val hostile = "</script><script>alert(1)</script>'\"\\ "
        val js = EmbedHtml.jsString(hostile)
        assertTrue(js.startsWith("\"") && js.endsWith("\""))
        assertFalse("</" in js, js)
        assertFalse("<script" in js, js)
        assertFalse(" " in js)
        assertEquals("\"abc-_\"", EmbedHtml.jsString("abc-_"))
    }

    @Test
    fun attributesAndTextAreEscaped() {
        assertEquals("&lt;a&gt; &amp; &quot;b&quot; &#39;c&#39;", EmbedHtml.attribute("<a> & \"b\" 'c'"))
    }

    @Test
    fun theCspCoversOnlyMeTimesOwnPage() {
        val csp =
            EmbedHtml.csp(
                scripts = setOf("https://www.youtube.com"),
                frames = setOf("https://www.youtube-nocookie.com"),
            )
        assertTrue("default-src 'none'" in csp)
        assertTrue("script-src 'unsafe-inline' https://www.youtube.com" in csp)
        assertTrue("frame-src https://www.youtube-nocookie.com" in csp)
        assertFalse("sandbox" in csp, "nothing that would restrict the player's own frame")
    }
}
