package app.metime.core.shows

import app.metime.core.lookup.HtmlScanner

/**
 * The feeds an HTML page announces with `<link rel="alternate" type="application/rss+xml|atom+xml">`
 * (research R6, contracts/feed-format.md). A linear scan of the page's first 2 MB; no request is
 * made for any guess such as `/feed`.
 */
object FeedDiscovery {
    const val PAGE_MAX = 2 * 1_024 * 1_024
    private const val FEEDS_MAX = 10
    private const val TITLE_MAX = 200
    private val types =
        setOf("application/rss+xml", "application/atom+xml", "application/feed+xml", "application/rdf+xml")

    fun feeds(
        html: String,
        pageUrl: String,
    ): List<FoundFeed> =
        HtmlScanner
            .tags(html.take(PAGE_MAX), "link")
            .filter { attributes ->
                val rel = attributes["rel"]?.lowercase()?.split(' ', '\t').orEmpty()
                "alternate" in rel && attributes["type"]?.lowercase()?.trim() in types
            }.mapNotNull { attributes ->
                val href = attributes["href"]?.let(HtmlEntities::decode) ?: return@mapNotNull null
                val url = FeedUrls.resolve(href, pageUrl)?.let(FeedUrls::https) ?: return@mapNotNull null
                FoundFeed(attributes["title"]?.let { FeedParser.plain(it, TITLE_MAX) }, url)
            }.distinctBy { it.url }
            .take(FEEDS_MAX)
            .toList()

    /** Last path segments that name a feed on their own (`/podcast/rss`, `/feed`). */
    private val feedNames = setOf("rss", "feed", "atom", "rss.xml", "feed.xml", "atom.xml", "podcast.xml", "index.xml")
    private val feedHints = listOf("feed", "rss", "podcast", "atom")

    /**
     * A feed address named in the page's own data, as podcast directories do (`"feedUrl":"…"`).
     * A plain character class, matched without recursion however long the value (review).
     */
    private val dataKey = Regex(""""(?:feedUrl|feed_url|rssUrl|rss_url|rssFeedUrl)"\s*:\s*"([^"]{1,2048})"""")

    /** What [linked] found, and whether its single feed may be followed without asking. */
    class Linked(
        val feeds: List<FoundFeed>,
        val followOne: Boolean,
    )

    /**
     * For a page that announces none ([feeds]): feeds it names in its data, then those it links in
     * its text (`<a href>` whose address looks like a feed), in page order. A single one is
     * followed without asking only when the page names it in its data or it's on the page's own
     * site; a lone link elsewhere may be a recommendation. Only used when adding from the app, where
     * each one is still read and checked before anything is saved.
     */
    fun linked(
        html: String,
        pageUrl: String,
    ): Linked {
        val page = html.take(PAGE_MAX)
        val named =
            dataKey
                .findAll(page)
                // JSON's escaped slash; any other escape isn't read, so the value is skipped.
                .map { it.groupValues[1].replace("\\/", "/") }
                .filterNot { '\\' in it }
                .let { feedUrls(it, pageUrl) }
                .toList()
        val anchors =
            HtmlScanner
                .tags(page, "a")
                .mapNotNull { it["href"]?.let(HtmlEntities::decode) }
                .let { feedUrls(it, pageUrl) }
        val urls = (named.asSequence() + anchors).distinct().take(FEEDS_MAX).toList()
        val pageHost = FeedUrls.host(pageUrl)
        val followOne =
            urls.singleOrNull()?.let { only -> only in named || sameSite(FeedUrls.host(only), pageHost) } == true
        return Linked(urls.map { FoundFeed(null, it) }, followOne)
    }

    private fun feedUrls(
        hrefs: Sequence<String>,
        pageUrl: String,
    ): Sequence<String> =
        hrefs
            .mapNotNull { href -> FeedUrls.resolve(href, pageUrl)?.let(FeedUrls::https) }
            .filter(::looksLikeFeed)

    private fun sameSite(
        a: String?,
        b: String?,
    ): Boolean {
        val x = a?.lowercase()?.removePrefix("www.") ?: return false
        val y = b?.lowercase()?.removePrefix("www.") ?: return false
        return x == y || x.endsWith(".$y") || y.endsWith(".$x")
    }

    private fun looksLikeFeed(url: String): Boolean {
        val path =
            url
                .substringAfter("://")
                .substringAfter('/', "")
                .substringBefore('?')
                .substringBefore('#')
                .lowercase()
                .trimEnd('/')
        val last = path.substringAfterLast('/')
        return last in feedNames ||
            last.endsWith(".rss") ||
            last.endsWith(".atom") ||
            (last.endsWith(".xml") && feedHints.any { it in path })
    }
}
