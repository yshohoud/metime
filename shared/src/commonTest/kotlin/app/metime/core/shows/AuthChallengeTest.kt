package app.metime.core.shows

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T042 (research R5): reading `WWW-Authenticate` and answering it, checked against the RFCs' own examples. */
class AuthChallengeTest {
    private val mufasa = Credentials("Mufasa", "Circle of Life")

    /** RFC 7616 §3.9.1. */
    private val rfcDigest =
        """realm="http-auth@example.org", qop="auth, auth-int", """ +
            """nonce="7ypf/xlj9XXwfDPEoM4URrv/xwf94BcCAzFZH4GiTo0v", """ +
            """opaque="FQhe/qaU925kfnzjCev0ciny7QMkPqMAFRtzCUYo5tdS""""
    private val rfcCnonce = "f2/wE4q74E6zIJEtWaHKaf5wv/H5QzzpXusqGemxURZJ"
    private val rfcUrl = "https://www.example.org/dir/index.html"

    private fun answer(
        headers: List<String>,
        credentials: Credentials = mufasa,
        url: String = rfcUrl,
        host: String = "www.example.org",
    ) = AuthChallenge.answer(headers, credentials, url, host, cnonce = { rfcCnonce })

    @Test
    fun basicMatchesRfc7617() {
        assertEquals(
            "Basic QWxhZGRpbjpvcGVuIHNlc2FtZQ==",
            answer(listOf("""Basic realm="WallyWorld""""), Credentials("Aladdin", "open sesame")),
        )
        // §2.1: UTF-8.
        assertEquals(
            "Basic dGVzdDoxMjPCow==",
            answer(listOf("Basic realm=foo, charset=\"UTF-8\""), Credentials("test", "123£")),
        )
    }

    @Test
    fun digestMd5MatchesRfc7616() {
        val header = answer(listOf("Digest $rfcDigest, algorithm=MD5"))!!
        val params = AuthChallenge.parse(listOf(header)).single().params
        assertEquals("8ca523f5e9506fed4657c9700eebdbec", params["response"])
        assertEquals("Mufasa", params["username"])
        assertEquals("/dir/index.html", params["uri"])
        assertEquals("auth", params["qop"])
        assertEquals("00000001", params["nc"])
        assertEquals(rfcCnonce, params["cnonce"])
        assertEquals("FQhe/qaU925kfnzjCev0ciny7QMkPqMAFRtzCUYo5tdS", params["opaque"])
        assertTrue(header.startsWith("Digest "))
    }

    @Test
    fun digestSha256MatchesRfc7616() {
        val header = answer(listOf("Digest $rfcDigest, algorithm=SHA-256"))!!
        assertEquals(
            "753927fa0e85d155564e2e272a28d1802ca10daf4496794697cf8db5856cb6c1",
            AuthChallenge.parse(listOf(header)).single().params["response"],
        )
        assertEquals("SHA-256", AuthChallenge.parse(listOf(header)).single().params["algorithm"])
    }

    @Test
    fun theStrongestOfferedChallengeIsAnswered() {
        // RFC 7616 §3.7's example offers SHA-256 and MD5 in separate headers; Basic is weakest.
        val offered =
            listOf(
                """Basic realm="http-auth@example.org"""",
                "Digest $rfcDigest, algorithm=MD5",
                "Digest $rfcDigest, algorithm=SHA-256",
            )
        val header = answer(offered)!!
        assertEquals("SHA-256", AuthChallenge.parse(listOf(header)).single().params["algorithm"])
        // Several challenges in one header line.
        val oneLine = answer(listOf("""Basic realm="x", Digest $rfcDigest, algorithm=MD5"""))!!
        assertTrue(oneLine.startsWith("Digest "), oneLine)
    }

    @Test
    fun parsingHandlesQuotedAndUnquotedParams() {
        val parsed =
            AuthChallenge.parse(
                listOf("""Newauth realm="apps", type=1, title="Login to \"apps\"", Basic realm="simple""""),
            )
        assertEquals(listOf("newauth", "basic"), parsed.map { it.scheme })
        assertEquals("apps", parsed[0].params["realm"])
        assertEquals("1", parsed[0].params["type"])
        assertEquals("Login to \"apps\"", parsed[0].params["title"])
        assertEquals("simple", parsed[1].params["realm"])
    }

    @Test
    fun aDigestWithoutQopUsesTheOlderForm() {
        // RFC 2069 style: response = H(HA1:nonce:HA2), no nc or cnonce.
        val header =
            answer(
                listOf("""Digest realm="r", nonce="n""""),
                Credentials("u", "p"),
                url = "https://www.example.org/f",
            )!!
        val params = AuthChallenge.parse(listOf(header)).single().params
        assertNull(params["qop"])
        assertNull(params["cnonce"])
        val ha1 = md5("u:r:p")
        val ha2 = md5("GET:/f")
        assertEquals(md5("$ha1:n:$ha2"), params["response"])
    }

    @Test
    fun unsupportedChallengesGetNoAnswer() {
        assertNull(answer(listOf("Bearer realm=\"x\"")))
        assertNull(answer(listOf("""Digest realm="r", nonce="n", qop="auth-int"""")))
        assertNull(answer(listOf("""Digest realm="r", nonce="n", algorithm=SHA-512-256""")))
        assertNull(answer(emptyList()))
    }

    @Test
    fun onlyTheFeedsOwnHostOverHttpsIsAnswered() {
        val basic = listOf("Basic realm=x")
        assertNull(answer(basic, url = "http://www.example.org/feed"), "never over http")
        assertNull(answer(basic, url = "https://other.example.org/feed"), "never to another host")
        assertNull(answer(basic, url = "https://www.example.org.evil.com/feed"))
        assertTrue(answer(basic, url = "https://WWW.Example.org/feed") != null, "hosts compare without case")
    }

    /** Invariant 23: "never to another host or port" (US6 review). */
    @Test
    fun onlyTheFeedsOwnPortIsAnswered() {
        val basic = listOf("Basic realm=x")
        assertNull(answer(basic, url = "https://www.example.org:8443/feed"), "never to another port")
        assertNull(answer(basic, url = "https://www.example.org/feed", host = "www.example.org:8443"))
        assertTrue(answer(basic, url = "https://www.example.org:8443/feed", host = "www.example.org:8443") != null)
        assertTrue(answer(basic, url = "https://www.example.org:443/feed") != null, "https's own port is no port")
    }

    @Test
    fun theUriKeepsTheQuery() {
        val header = answer(listOf("Digest $rfcDigest"), url = "https://www.example.org/feed.xml?page=2#top")!!
        assertEquals("/feed.xml?page=2", AuthChallenge.parse(listOf(header)).single().params["uri"])
    }

    private fun md5(text: String) = okio.ByteString.Companion.run { text.encodeUtf8().md5().hex() }
}
