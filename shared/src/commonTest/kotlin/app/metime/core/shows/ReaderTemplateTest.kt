package app.metime.core.shows

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** T052 (research R10): the reader's HTML wrapper around already-sanitised content. */
class ReaderTemplateTest {
    private val page =
        ReaderTemplate.document(
            title = "First <post> & more",
            body = "<p>Hello &amp; <em>world</em></p>",
        )

    @Test
    fun locksThePageDown() {
        val csp = "default-src 'none'; img-src https:; style-src 'unsafe-inline'; base-uri 'none'; form-action 'none'"
        assertTrue("<meta http-equiv=\"Content-Security-Policy\" content=\"$csp\">" in page)
        assertTrue("<meta name=\"referrer\" content=\"no-referrer\">" in page)
        assertTrue(page.startsWith("<!DOCTYPE html>"))
        assertTrue(page.indexOf("Content-Security-Policy") < page.indexOf("<style>"), "the policy comes first")
        assertFalse("<script" in page.lowercase())
    }

    @Test
    fun usesTheSystemFontAndThemeColours() {
        assertTrue("-apple-system-body" in page, "Dynamic Type on iOS")
        assertTrue("system-ui" in page)
        assertTrue("prefers-color-scheme: dark" in page)
        assertTrue("--text:" in page && "--background:" in page && "--link:" in page)
        assertTrue("width=device-width" in page)
    }

    @Test
    fun escapesTheTitleOnceAndKeepsTheBodyAsGiven() {
        assertTrue("<h1>First &lt;post&gt; &amp; more</h1>" in page)
        assertTrue("<title>First &lt;post&gt; &amp; more</title>" in page)
        assertTrue("<p>Hello &amp; <em>world</em></p>" in page, "the sanitiser already escaped the body")
        assertFalse("&amp;amp;" in page)
        assertEquals(1, Regex("<h1>").findAll(page).count())
    }
}
