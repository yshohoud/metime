package app.metime.core.shows

import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * Answers a feed's sign-in challenge (research R5): reads `WWW-Authenticate` and builds the
 * `Authorization` header for Basic (RFC 7617) or Digest (RFC 7616, MD5 and SHA-256, `qop=auth`).
 * One builder for both apps, so they answer identically. Only ever after the server asked, only
 * to the host the credentials were given for, and only over https.
 */
@OptIn(ExperimentalUuidApi::class)
internal object AuthChallenge {
    data class Challenge(
        val scheme: String,
        val params: Map<String, String>,
    )

    /** Every challenge in [headers]; a header may hold several, separated by commas. */
    fun parse(headers: List<String>): List<Challenge> = headers.flatMap { Scanner(it).challenges() }

    /**
     * The `Authorization` header answering the strongest challenge MeTime supports in [headers],
     * or null: nothing supported, not https, or [url]'s host and port aren't [credentialHost]
     * (an origin, [FeedUrls.origin]: `a.com:8443` isn't `a.com`).
     */
    fun answer(
        headers: List<String>,
        credentials: Credentials,
        url: String,
        credentialHost: String,
        cnonce: () -> String = { Uuid.random().toHexString() },
    ): String? {
        val origin = FeedUrls.origin(url) ?: return null
        if (!FeedUrls.isSecure(url)) return null
        if (origin != credentialHost.lowercase()) return null
        val challenges = parse(headers)
        val digest =
            challenges
                .filter { it.scheme == "digest" }
                .mapNotNull { challenge -> digestAlgorithm(challenge)?.let { challenge to it } }
                .maxByOrNull { (_, algorithm) -> algorithm.strength }
        if (digest != null) {
            val (challenge, algorithm) = digest
            return digest(challenge, algorithm, credentials, requestUri(url), cnonce())
        }
        if (challenges.any { it.scheme == "basic" }) {
            return "Basic " + "${credentials.username}:${credentials.password}".encodeUtf8().base64()
        }
        return null
    }

    private enum class Algorithm(
        val token: String,
        val strength: Int,
        val hash: (ByteString) -> ByteString,
    ) {
        MD5("MD5", 1, { it.md5() }),
        SHA256("SHA-256", 2, { it.sha256() }),
    }

    /** The challenge's algorithm, or null when MeTime can't answer it (another algorithm, `-sess`, only `auth-int`). */
    private fun digestAlgorithm(challenge: Challenge): Algorithm? {
        if (challenge.params["nonce"] == null || challenge.params["realm"] == null) return null
        val qop = challenge.params["qop"]
        if (qop != null && "auth" !in qopOptions(qop)) return null
        val name = challenge.params["algorithm"] ?: return Algorithm.MD5
        return Algorithm.entries.firstOrNull { it.token.equals(name, ignoreCase = true) }
    }

    private fun qopOptions(qop: String) = qop.split(',').map { it.trim().lowercase() }

    private fun digest(
        challenge: Challenge,
        algorithm: Algorithm,
        credentials: Credentials,
        uri: String,
        cnonce: String,
    ): String {
        fun h(text: String) = algorithm.hash(text.encodeUtf8()).hex()
        val realm = challenge.params.getValue("realm")
        val nonce = challenge.params.getValue("nonce")
        val ha1 = h("${credentials.username}:$realm:${credentials.password}")
        val ha2 = h("GET:$uri")
        val withQop = challenge.params["qop"] != null
        val response = if (withQop) h("$ha1:$nonce:$NONCE_COUNT:$cnonce:auth:$ha2") else h("$ha1:$nonce:$ha2")
        val fields =
            buildList {
                add("username=" + quoted(credentials.username))
                add("realm=" + quoted(realm))
                add("uri=" + quoted(uri))
                if (challenge.params["algorithm"] != null) add("algorithm=${algorithm.token}")
                add("nonce=" + quoted(nonce))
                if (withQop) {
                    add("nc=$NONCE_COUNT")
                    add("cnonce=" + quoted(cnonce))
                    add("qop=auth")
                }
                add("response=" + quoted(response))
                challenge.params["opaque"]?.let { add("opaque=" + quoted(it)) }
            }
        return "Digest " + fields.joinToString(", ")
    }

    /** One request per challenge: the fetcher retries once, so the count is always 1. */
    private const val NONCE_COUNT = "00000001"

    private fun quoted(value: String) = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    /** The path and query, as the request line has them. */
    private fun requestUri(url: String): String {
        val afterHost = url.substringAfter("://").substringBefore('#')
        val slash = afterHost.indexOfFirst { it == '/' || it == '?' }
        val tail = if (slash < 0) "/" else afterHost.substring(slash)
        return if (tail.startsWith("?")) "/$tail" else tail
    }

    /** RFC 9110 §11.6.1: `scheme [token68 | auth-param *("," auth-param)]`, challenges comma-separated. */
    private class Scanner(
        private val text: String,
    ) {
        private var at = 0

        fun challenges(): List<Challenge> {
            val found = mutableListOf<Challenge>()
            var scheme: String? = null
            var params = mutableMapOf<String, String>()
            while (nextItem()) {
                val token = token()
                val value = if (token.isEmpty()) null else valueAfter()
                when {
                    token.isEmpty() -> at++ // A stray character: skipped.
                    // A param without a scheme before it is malformed; it's dropped.
                    value != null -> if (scheme != null) params[token.lowercase()] = value
                    else -> {
                        scheme?.let { found += Challenge(it, params) }
                        scheme = token.lowercase()
                        params = mutableMapOf()
                    }
                }
            }
            scheme?.let { found += Challenge(it, params) }
            return found
        }

        /** Skips separators; false at the end. */
        private fun nextItem(): Boolean {
            skip { it == ' ' || it == '\t' || it == ',' }
            return at < text.length
        }

        /** `= value` after a param name, or null when the token was a scheme. */
        private fun valueAfter(): String? {
            skip { it == ' ' || it == '\t' }
            if (at >= text.length || text[at] != '=') return null
            at++
            skip { it == ' ' || it == '\t' }
            return if (at < text.length && text[at] == '"') quotedString() else token()
        }

        private fun skip(what: (Char) -> Boolean) {
            while (at < text.length && what(text[at])) at++
        }

        private fun token(): String {
            val start = at
            skip { it !in " \t,=\"" }
            return text.substring(start, at)
        }

        private fun quotedString(): String {
            at++
            val out = StringBuilder()
            while (at < text.length && text[at] != '"') {
                if (text[at] == '\\' && at + 1 < text.length) at++
                out.append(text[at])
                at++
            }
            at++
            return out.toString()
        }
    }
}
