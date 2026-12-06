package app.metime.core.shows

import app.metime.core.lookup.HtmlScanner

/**
 * The feeds an HTML page announces with `<link rel="alternate" type="application/rss+xml|atom+xml">`
 * (research R6, contracts/feed-format.md). A linear scan of the page's first 2 MB; no request is
 * made for any guess such as `/feed`.
 */
object FeedDiscovery {
    private const val PAGE_MAX = 2 * 1_024 * 1_024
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
}
