package app.metime.core.shows

import app.metime.core.capture.LinkNormalizer
import kotlin.concurrent.Volatile

/** Addresses in feeds (data-model.md Validation "Every address"): resolved, checked, never with a user or password. */
internal object FeedUrls {
    const val URL_MAX = 2_048

    /**
     * Addresses kept as given, http included: a local test server (UI tests). Set only through
     * [app.metime.core.AppCore.testFeedAddresses], by debug builds and tests; never in release.
     */
    @Volatile
    var testAddresses: TestFeedAddresses? = null

    /** Whether [url] may be fetched and played: https, or a test address. */
    fun isSecure(url: String): Boolean = url.startsWith("https://") || isTestAddress(url)

    private val loopback = setOf("127.0.0.1", "localhost", "::1", "[::1]", "10.0.2.2")

    /** A loopback address the test hook allows, with no user in it (US1 review): never anything else. */
    fun isTestAddress(url: String): Boolean {
        val hook = testAddresses ?: return false
        val parts = LinkNormalizer.parse(url) ?: return false
        return parts.userInfo == null && parts.host.lowercase() in loopback && hook.allows(url)
    }

    private val scheme = Regex("^[A-Za-z][A-Za-z0-9+.-]*:")

    /** [raw] made absolute against [base] (a relative path, `/path`, `//host/path`), or null. */
    fun resolve(
        raw: String,
        base: String?,
    ): String? {
        val value = raw.trim()
        if (value.isEmpty() || value.length > URL_MAX) return null
        if (scheme.containsMatchIn(value)) return value
        val root = base?.let(LinkNormalizer::parse) ?: return null
        val origin = "${root.scheme}://${root.host}" + (root.port?.let { ":$it" } ?: "")
        return when {
            value.startsWith("//") -> "${root.scheme}:$value"
            value.startsWith("/") -> origin + value
            value.startsWith("?") || value.startsWith("#") -> base.substringBefore('#').substringBefore('?') + value
            else -> {
                val path = root.path.substringBeforeLast('/', "")
                "$origin$path/$value"
            }
        }.takeIf { it.length <= URL_MAX }
    }

    /** An http(s) address with a host and no user or password, as given. */
    fun isWeb(url: String): Boolean {
        val parts = LinkNormalizer.parse(url) ?: return false
        return parts.scheme in setOf("http", "https") &&
            parts.userInfo == null &&
            host(url) != null &&
            url.length <= URL_MAX
    }

    /** [url] as https (http upgraded, research R4), or null when it isn't a usable web address. */
    fun https(url: String): String? {
        if (!isWeb(url)) return null
        if (isTestAddress(url)) return url.trim()
        val parts = LinkNormalizer.parse(url) ?: return null
        if (parts.scheme == "https") return url.trim()
        // An explicit http port would point https at the wrong port: it goes with the upgrade.
        val after = url.trim().substring("http://".length)
        val cut = after.indexOfFirst { it == '/' || it == '?' || it == '#' }
        val tail = if (cut < 0) "" else after.substring(cut)
        return "https://${parts.host}" + (parts.port?.takeIf { it != HTTP_PORT }?.let { ":$it" } ?: "") + tail
    }

    private const val HTTP_PORT = 80
    private const val HTTPS_PORT = 443

    private fun defaultPort(scheme: String) = if (scheme == "https") HTTPS_PORT else HTTP_PORT

    /** Host and port, for credentials: `a.com:8443` isn't `a.com` (US1 review). */
    fun origin(url: String): String? =
        LinkNormalizer.parse(url)?.let { parts ->
            parts.host
                .lowercase()
                .takeIf { it.isNotEmpty() }
                ?.let { host -> host + (parts.port?.takeIf { it != defaultPort(parts.scheme) }?.let { ":$it" } ?: "") }
        }

    /** The lower-case host of [url], or null. */
    fun host(url: String): String? =
        LinkNormalizer
            .parse(url)
            ?.host
            ?.lowercase()
            ?.takeIf { it.isNotEmpty() }

    /** A web page address from a feed: http(s), resolved, or null. */
    fun web(
        raw: String?,
        base: String?,
    ): String? = raw?.let { resolve(it, base) }?.takeIf(::isWeb)

    /** A file or picture address from a feed: https (http upgraded), resolved, or null. */
    fun secure(
        raw: String?,
        base: String?,
    ): String? = raw?.let { resolve(it, base) }?.let(::https)

    /**
     * A picture address from a feed: as [secure], and only on a public host (no private, loopback,
     * link-local or `.local` address outside the test hook; invariant 20, CLEANUP feature 002).
     */
    fun picture(
        raw: String?,
        base: String?,
    ): String? =
        secure(raw, base)?.takeIf { address ->
            isTestAddress(address) || LinkNormalizer.parse(address)?.host?.let(LinkNormalizer::isPublicHost) == true
        }
}
