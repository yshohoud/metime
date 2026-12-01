package app.metime.core.capture

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T020: pulling the link, title and shared text out of a share (FR-003, FR-004, FR-009, research.md R3). */
class ShareParserTest {
    private fun link(payload: SharePayload): ParsedLink = assertIs<ShareParse.Link>(ShareParser.parse(payload)).link

    @Test
    fun theUrlFieldWinsOverLinksInTheText() {
        val parsed = link(SharePayload(url = "https://a.example/one", text = "see https://b.example/two"))
        assertEquals("https://a.example/one", parsed.url)
        assertEquals("see https://b.example/two", parsed.sharedText)
    }

    @Test
    fun theFirstWebLinkInTheTextIsTheItem() {
        val parsed = link(SharePayload(text = "Watch this: https://a.example/x, then https://b.example/y."))
        assertEquals("https://a.example/x", parsed.url)
        assertEquals("Watch this: , then https://b.example/y.", parsed.sharedText)
    }

    @Test
    fun trailingPunctuationIsNotPartOfTheLink() {
        assertEquals("https://a.example/x", link(SharePayload(text = "(https://a.example/x)")).url)
        assertEquals("https://a.example/x", link(SharePayload(text = "https://a.example/x.")).url)
        assertEquals(
            "https://en.example/Thing_(film)",
            link(SharePayload(text = "https://en.example/Thing_(film)")).url,
        )
    }

    @Test
    fun aShareWithOnlyTheLinkHasNoSharedText() {
        assertNull(link(SharePayload(text = "  https://a.example/x  ")).sharedText)
    }

    @Test
    fun noWebLinkMeansNothingToSave() {
        assertIs<ShareParse.NoLink>(ShareParser.parse(SharePayload(text = "just some words")))
        assertIs<ShareParse.NoLink>(ShareParser.parse(SharePayload()))
        assertIs<ShareParse.NoLink>(ShareParser.parse(SharePayload(subject = "A title", text = "")))
    }

    @Test
    fun otherSchemesAreUnsupported() {
        listOf(
            SharePayload(text = "ftp://files.example/a.zip"),
            SharePayload(url = "file:///private/var/mobile/a.pdf"),
            SharePayload(text = "javascript:alert(1)"),
        ).forEach {
            val result = assertIs<ShareParse.Unsupported>(ShareParser.parse(it), "$it")
            assertEquals(LinkProblem.NOT_WEB, result.reason)
        }
    }

    @Test
    fun malformedAndOverlongLinksAreRejected() {
        assertEquals(
            LinkProblem.MALFORMED,
            assertIs<ShareParse.Unsupported>(
                ShareParser.parse(SharePayload(url = "https://user:pw@a.example/x")),
            ).reason,
        )
        assertEquals(
            LinkProblem.TOO_LONG,
            assertIs<ShareParse.Unsupported>(
                ShareParser.parse(SharePayload(url = "https://a.example/" + "x".repeat(2_100))),
            ).reason,
        )
    }

    @Test
    fun theTitleIsTheSubjectThenATitleLikeLineThenTheReadableAddress() {
        assertEquals(
            "Why Slow Mornings Matter",
            link(SharePayload(text = "https://a.example/x", subject = "  Why Slow Mornings Matter  ")).title,
        )
        assertEquals(
            "A great talk on attention",
            link(SharePayload(text = "A great talk on attention\nhttps://a.example/x")).title,
        )
        assertEquals(
            "a.example/articles/slow mornings",
            link(SharePayload(url = "https://www.a.example/articles/slow%20mornings?x=1")).title,
        )
        // A subject that is just the link again doesn't count as a title.
        assertEquals(
            "a.example/x",
            link(SharePayload(text = "https://a.example/x", subject = "https://a.example/x")).title,
        )
    }

    @Test
    fun titlesAreCleanedAndLimited() {
        val title =
            link(
                SharePayload(url = "https://a.example/x", subject = "Bell\u0007 and ‮bidi‬ " + "y".repeat(600)),
            ).title
        assertTrue(title.length <= 500)
        assertTrue('\u0007' !in title && '‮' !in title)
    }

    @Test
    fun sharedTextIsKeptUpToItsLimit() {
        val long = "z".repeat(12_000)
        val parsed = link(SharePayload(text = "https://a.example/x $long"))
        assertEquals(10_000, parsed.sharedText!!.length)
    }
}
