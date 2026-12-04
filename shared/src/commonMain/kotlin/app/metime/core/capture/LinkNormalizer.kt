package app.metime.core.capture

/**
 * Normalises shared links (research.md R3): lower-cased scheme and host, no fragment, no default
 * port, no tracking-only parameters. Pure functions shared by both platforms (Constitution IV).
 */
object LinkNormalizer {
    /** The parts of an absolute link, with the query kept as raw `key=value` pairs. */
    internal data class Parts(
        val scheme: String,
        val userInfo: String?,
        val host: String,
        val port: Int?,
        val path: String,
        val query: List<String>,
    ) {
        fun format(): String {
            val authority = host + (port?.let { ":$it" } ?: "")
            val q = if (query.isEmpty()) "" else "?" + query.joinToString("&")
            return "$scheme://$authority$path$q"
        }
    }

    private val linkPattern = Regex("^([A-Za-z][A-Za-z0-9+.-]*)://([^/?#]*)([^?#]*)(\\?[^#]*)?(#.*)?$")
    private val hostPattern = Regex("^[A-Za-z0-9._~%-]+$|^\\[[0-9A-Fa-f:.]+]$")

    /** Parameters that only track the share, whatever the site (research.md R3). */
    private val trackingKeys =
        setOf(
            "fbclid",
            "gclid",
            "dclid",
            "msclkid",
            "mc_cid",
            "mc_eid",
            "igsh",
            "igshid",
            "si",
            "ref_src",
            "ref_url",
            "_branch_match_id",
            "mibextid",
            "sfnsn",
        )

    private const val HTTPS_PORT = 443
    private const val SCHEME_AUTHORITY_PATH = 3
    private const val HTTP_PORT = 80

    private val xHosts =
        setOf("x.com", "twitter.com", "mobile.twitter.com", "mobile.x.com", "www.x.com", "www.twitter.com")

    /** Splits [url] into its parts, or null when it isn't an absolute link with a host. */
    internal fun parse(url: String): Parts? {
        val groups = linkPattern.matchEntire(url.trim())?.groupValues ?: return null
        val (scheme, authority, path) = groups.drop(1)
        val query = groups.drop(1 + SCHEME_AUTHORITY_PATH).first()
        val userInfo = authority.substringBeforeLast('@', missingDelimiterValue = "").ifEmpty { null }
        val hostPort = authority.substringAfterLast('@')
        val host: String
        val port: Int?
        if (hostPort.startsWith("[")) {
            host = hostPort.substringBefore(']') + "]"
            port = hostPort.substringAfter("]:", "").toIntOrNull()
        } else {
            host = hostPort.substringBefore(':')
            val rawPort = hostPort.substringAfter(':', "")
            if (rawPort.isNotEmpty() && rawPort.toIntOrNull() == null) return null
            port = rawPort.toIntOrNull()
        }
        if (host.isEmpty() || !hostPattern.matches(host)) return null
        val pairs = query.removePrefix("?").split('&').filter { it.isNotEmpty() }
        return Parts(scheme.lowercase(), userInfo, host.lowercase(), port, path, pairs)
    }

    /**
     * True when [host] names a public place: not localhost, `.local`, or an IP literal in a loopback,
     * private, link-local or unique-local range (review M5, contracts/details-lookup.md).
     */
    fun isPublicHost(host: String): Boolean {
        val h = host.lowercase().removePrefix("[").removeSuffix("]")
        return when {
            h.isEmpty() || h == "localhost" || h.endsWith(".localhost") || h.endsWith(".local") -> false
            ':' in h -> !isPrivateIpv6(h)
            // Short, decimal, octal or hex forms ("127.1", "2130706433", "0x7f000001", "010.0.0.1"): the
            // system resolver accepts them as addresses, so they're never treated as public names.
            looksNumeric(h) -> ipv4(h)?.let { !isPrivateIpv4(it) } ?: false
            else -> true
        }
    }

    /** A host made only of digits, dots and hex markers, which resolvers read as an IPv4 address. */
    private fun looksNumeric(h: String): Boolean =
        h.split('.').all { part -> part.isNotEmpty() && (part.all(Char::isDigit) || part.startsWith("0x")) }

    /**
     * IPv6 literals are parsed into their eight groups and checked by value, so every spelling of
     * an address ("::1", "0:0:0:0:0:0:0:1") is judged the same (batch 3 re-review M3). One that
     * doesn't parse is never treated as public.
     */
    @Suppress("MagicNumber") // Group positions are the address layout (RFC 4291).
    private fun isPrivateIpv6(h: String): Boolean {
        val g = ipv6Groups(h) ?: return true
        val first = g[0]
        return when {
            (0..4).all { g[it] == 0 } && g[5] == GROUP_MAX -> isPrivateIpv4(ipv4Of(g[6], g[7])) // ::ffff:0:0/96
            (0..5).all { g[it] == 0 } -> g[6] == 0 && g[7] <= 1 || isPrivateIpv4(ipv4Of(g[6], g[7])) // ::, ::1, ::/96
            first and UNIQUE_LOCAL_MASK == UNIQUE_LOCAL -> true // fc00::/7
            first and LINK_LOCAL_MASK == LINK_LOCAL -> true // fe80::/10
            first and MULTICAST_MASK == MULTICAST -> true // ff00::/8
            else -> false
        }
    }

    private fun ipv4Of(
        high: Int,
        low: Int,
    ): List<Int> = listOf(high shr BYTE_BITS, high and BYTE_MAX, low shr BYTE_BITS, low and BYTE_MAX)

    /** The eight 16-bit groups of an IPv6 literal (with "::" and an optional dotted IPv4 tail), or null. */
    private fun ipv6Groups(h: String): IntArray? {
        val halves = h.split("::")
        if (halves.size > 2) return null
        val head = groupsOf(halves[0]) ?: return null
        val tail = if (halves.size == 2) groupsOf(halves[1]) ?: return null else emptyList()
        val missing = IPV6_GROUPS - head.size - tail.size
        val valid = if (halves.size == 2) missing >= 1 else missing == 0
        return if (valid) (head + List(missing) { 0 } + tail).toIntArray() else null
    }

    /** Groups in one side of "::": hex groups of up to four digits, the last possibly a dotted IPv4. */
    private fun groupsOf(part: String): List<Int>? {
        if (part.isEmpty()) return emptyList()
        val pieces = part.split(':')
        val out = mutableListOf<Int>()
        for ((index, piece) in pieces.withIndex()) {
            if (index == pieces.lastIndex && '.' in piece) {
                // Two groups from the four bytes: (b0, b1) and (b2, b3).
                ipv4(piece)?.chunked(2) { (high, low) -> (high shl BYTE_BITS) or low }?.let(out::addAll) ?: return null
            } else {
                if (piece.isEmpty() || piece.length > HEX_DIGITS) return null
                out += piece.toIntOrNull(HEX) ?: return null
            }
        }
        return out
    }

    /** The four parts of a plain dotted-decimal IPv4 literal (no leading zeros), or null. */
    private fun ipv4(h: String): List<Int>? =
        h
            .split('.')
            .map { part -> part.takeIf { it.length == 1 || !it.startsWith('0') }?.toIntOrNull() ?: return null }
            .takeIf { parts -> parts.size == IPV4_PARTS && parts.all { it in 0..IPV4_MAX } }

    private fun isPrivateIpv4(parts: List<Int>): Boolean =
        parts[0] >= MULTICAST_START ||
            PRIVATE_IPV4_RANGES.any { (first, second) -> parts[0] == first && (second == null || parts[1] in second) }

    private const val IPV4_PARTS = 4
    private const val IPV4_MAX = 255
    private const val MULTICAST_START = 224
    private const val HEX = 16
    private const val GROUP_MAX = 0xFFFF
    private const val BYTE_MAX = 0xFF
    private const val BYTE_BITS = 8
    private const val IPV6_GROUPS = 8
    private const val HEX_DIGITS = 4
    private const val UNIQUE_LOCAL_MASK = 0xFE00
    private const val UNIQUE_LOCAL = 0xFC00
    private const val LINK_LOCAL_MASK = 0xFFC0
    private const val LINK_LOCAL = 0xFE80
    private const val MULTICAST_MASK = 0xFF00
    private const val MULTICAST = 0xFF00

    /**
     * Non-public IPv4 blocks as the first octet and the second octet's range (null for any):
     * 0/8, 127/8, 10/8, 100.64/10 (carrier NAT), 172.16/12, 192.168/16 and 169.254/16; 224 and up
     * (multicast and reserved) are checked separately.
     */
    @Suppress("MagicNumber") // Address blocks are data.
    private val PRIVATE_IPV4_RANGES: List<Pair<Int, IntRange?>> =
        listOf(0 to null, 127 to null, 10 to null, 100 to 64..127, 172 to 16..31, 192 to 168..168, 169 to 254..254)

    /** The link as MeTime stores it: same address, minus tracking parameters and fragment. */
    fun normalize(url: String): String {
        val parts = parse(url) ?: return url.trim()
        val defaultPort =
            (parts.scheme == "https" && parts.port == HTTPS_PORT) || (parts.scheme == "http" && parts.port == HTTP_PORT)
        val isXPost = parts.host in xHosts && "/status/" in parts.path
        val query =
            parts.query.filterNot { pair ->
                val key = pair.substringBefore('=').lowercase()
                val value = pair.substringAfter('=', "")
                key.startsWith("utm_") ||
                    key in trackingKeys ||
                    (key == "feature" && value.equals("share", ignoreCase = true)) ||
                    (isXPost && (key == "s" || key == "t"))
            }
        val path = if (parts.path == "/") "" else parts.path
        return parts.copy(port = if (defaultPort) null else parts.port, path = path, query = query).format()
    }

    /**
     * The generic identity of a normalised link (research.md R4): https, no `www.`, no trailing
     * slash, parameters sorted. Two links with the same identity are the same item.
     */
    fun identity(normalized: String): String {
        val parts = parse(normalized) ?: return normalized
        val host = parts.host.removePrefix("www.")
        val path = parts.path.trimEnd('/')
        val query = parts.query.sorted()
        return Parts("https", null, host, parts.port, path, query).format()
    }
}
