package app.metime.core.capture

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** T021: tracking parts removed, everything else kept (research.md R3, FR-011). */
class LinkNormalizerTest {
    private fun n(url: String) = LinkNormalizer.normalize(url)

    @Test
    fun schemeAndHostAreLowerCasedAndTheFragmentDropped() {
        assertEquals("https://example.com/Path/Case?Q=1", n("HTTPS://Example.COM/Path/Case?Q=1#section"))
        assertEquals("http://example.com/a", n("http://example.com/a"))
    }

    @Test
    fun anEmptyPathLosesItsSlashAndDefaultPortsGo() {
        assertEquals("https://example.com", n("https://example.com/"))
        assertEquals("https://example.com/a", n("https://example.com:443/a"))
        assertEquals("http://example.com:8080/a", n("http://example.com:8080/a"))
    }

    @Test
    fun everyTrackingParameterIsRemoved() {
        listOf(
            "utm_source=x",
            "utm_medium=x",
            "utm_campaign=x",
            "utm_term=x",
            "utm_content=x",
            "utm_id=x",
            "fbclid=x",
            "gclid=x",
            "dclid=x",
            "msclkid=x",
            "mc_cid=x",
            "mc_eid=x",
            "igsh=x",
            "igshid=x",
            "si=x",
            "feature=share",
            "ref_src=x",
            "ref_url=x",
            "_branch_match_id=x",
            "mibextid=x",
            "sfnsn=mo", // Facebook's app, sharing a reel (seen 2026-12-02)
        ).forEach { tracking ->
            assertEquals("https://example.com/a?keep=1", n("https://example.com/a?keep=1&$tracking"), tracking)
            assertEquals("https://example.com/a", n("https://example.com/a?$tracking"), tracking)
        }
    }

    @Test
    fun otherParametersStayInOrder() {
        assertEquals(
            "https://example.com/watch?v=abc&t=42&list=x",
            n("https://example.com/watch?v=abc&utm_source=a&t=42&list=x"),
        )
        assertEquals("https://example.com/a?feature=youtu.be", n("https://example.com/a?feature=youtu.be"))
    }

    @Test
    fun xPostShareParametersAreRemovedOnlyOnX() {
        assertEquals("https://x.com/jack/status/20", n("https://x.com/jack/status/20?s=46&t=AbCdEf"))
        assertEquals("https://twitter.com/jack/status/20", n("https://twitter.com/jack/status/20?s=20"))
        assertEquals("https://example.com/a?s=46&t=10", n("https://example.com/a?s=46&t=10"))
    }

    @Test
    fun theGenericIdentityIgnoresWwwTrailingSlashesAndParameterOrder() {
        val key = LinkNormalizer.identity("https://www.example.com/a/?b=2&a=1")
        assertEquals("https://example.com/a?a=1&b=2", key)
        assertEquals(key, LinkNormalizer.identity("https://example.com/a?a=1&b=2"))
    }

    /** Invariant 21, batch 3 review M3: only public hosts are ever fetched. */
    @Test
    fun onlyPublicHostsAreFetched() {
        val public =
            listOf(
                "example.com",
                "93.184.216.34",
                "[2606:2800:220:1::]",
                "2606:2800:220:1::",
                "8.8.8.8",
                "2001:4860:4860:0:0:0:0:8888",
                "::ffff:8.8.8.8",
                "fec0::1",
            )
        val private =
            listOf(
                "localhost",
                "a.local",
                "127.0.0.1",
                "127.0.0.2",
                "0.0.0.0",
                "10.1.2.3",
                "172.16.0.1",
                "172.31.9.9",
                "192.168.1.1",
                "169.254.1.1",
                "100.64.0.1",
                "100.127.255.255",
                "224.0.0.1",
                "255.255.255.255",
                "::1",
                "[::1]",
                "::",
                "fd00::1",
                "[fd00::1]",
                "fc00::1",
                "fe80::1",
                "[fe80::1]",
                "ff02::1",
                "::ffff:127.0.0.1",
                "[::ffff:10.0.0.1]",
                "::ffff:7f00:1",
                "0:0:0:0:0:0:0:1",
                "0:0:0:0:0:ffff:c0a8:101",
                "::127.0.0.1",
                "FD00:0:0::1",
                "0000:0000::0001",
                "fe9f::1",
                "::ffff:0:0",
                "1::2::3",
                "12345::1",
                "::g",
                "127.1",
                "2130706433",
                "0x7f000001",
                "010.0.0.1",
            )
        public.forEach { assertTrue(LinkNormalizer.isPublicHost(it), it) }
        private.forEach { assertFalse(LinkNormalizer.isPublicHost(it), it) }
    }
}
