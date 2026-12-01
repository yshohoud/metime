package app.metime.core.capture

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** T077 (FR-026, research.md R3): outgoing-link wrappers are unwrapped on the device, never contacted. */
class WrapperUnwrapTest {
    private fun saved(shared: String): String =
        assertIs<ShareParse.Link>(ShareParser.parse(SharePayload(text = shared))).link.url

    @Test
    fun eachKnownWrapperUnwrapsToItsTarget() {
        val target = "https://example.com/a?b=1"
        val encoded = "https%3A%2F%2Fexample.com%2Fa%3Fb%3D1"
        val wrapped =
            listOf(
                "https://l.facebook.com/l.php?u=$encoded&h=AT0abc",
                "https://lm.facebook.com/l.php?u=$encoded&h=AT0abc",
                "https://l.instagram.com/?u=$encoded&e=ATx",
                "https://l.threads.net/?u=$encoded&e=AT1",
                "https://www.google.com/url?q=$encoded&sa=D&ust=1",
                "https://www.google.com/url?sa=t&url=$encoded",
                "https://out.reddit.com/t3_abc?url=$encoded&token=x",
            )
        wrapped.forEach { assertEquals(target, saved(it), it) }
    }

    @Test
    fun theTargetIsNormalisedLikeAnyLink() {
        val shared = "https://l.facebook.com/l.php?u=https%3A%2F%2FWWW.Example.com%2Fa%3Futm_source%3Dfb%26id%3D7&h=x"
        assertEquals("https://www.example.com/a?id=7", saved(shared))
    }

    @Test
    fun aWrapperInsideAWrapperIsUnwrappedToo() {
        val inner = "https%3A%2F%2Fwww.google.com%2Furl%3Fq%3Dhttps%253A%252F%252Fexample.com%252Fx"
        assertEquals("https://example.com/x", saved("https://l.facebook.com/l.php?u=$inner"))
    }

    @Test
    fun wrappersWithoutAReadableTargetStayAsShared() {
        listOf(
            "https://t.co/abc123",
            "https://lnkd.in/xyz",
            "https://l.facebook.com/l.php?h=AT0", // no target
            "https://l.facebook.com/l.php?u=javascript%3Aalert(1)", // not a web address
            "https://l.facebook.com/l.php?u=ftp%3A%2F%2Ffiles.example.com%2Fa", // not http(s)
            "https://www.google.com/search?q=https%3A%2F%2Fexample.com", // a search, not a wrapper
        ).forEach { assertEquals(LinkNormalizer.normalize(it), saved(it), it) }
    }
}
