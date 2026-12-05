package app.metime.core.shows

import app.metime.core.shows.FeedParser.NS
import app.metime.core.shows.FeedParser.Node
import app.metime.core.shows.FeedParser.items

/** RSS 2.0 and RSS 1.0 (contracts/feed-format.md "Show fields", "Item fields"). */
internal object Rss {
    fun read(
        root: Node,
        base: String,
    ): ParsedFeed? {
        val rss1 = root.local == "RDF"
        val channel = root.child(if (rss1) NS.RSS1 else "", "channel") ?: if (rss1) null else return null
        val ns = if (rss1) NS.RSS1 else ""
        val items = root.items().map { item(it, ns, base) }
        val c = channel ?: root
        return FeedParser.feed(
            title = c.child(ns, "title")?.text() ?: c.child(NS.ITUNES, "title")?.text(),
            author =
                c.child(NS.ITUNES, "author")?.text()
                    ?: c.child(ns, "managingEditor")?.text()
                    ?: c.child(NS.DC, "creator")?.text(),
            description =
                c.child(NS.ITUNES, "summary")?.text()?.takeIf { it.isNotBlank() }
                    ?: c.child(ns, "description")?.text(),
            webUrl = c.child(ns, "link")?.text() ?: atomLink(c, "alternate"),
            artworkUrl =
                c.child(NS.ITUNES, "image")?.attribute("href")
                    ?: c.child(ns, "image")?.child(ns, "url")?.text()
                    ?: root.child(ns, "image")?.child(ns, "url")?.text()
                    ?: c.child(NS.MEDIA, "thumbnail")?.attribute("url"),
            newFeedUrl = c.child(NS.ITUNES, "new-feed-url")?.text(),
            items = items,
            base = base,
        )
    }

    private fun atomLink(
        node: Node,
        rel: String,
    ): String? = node.all(NS.ATOM, "link").firstOrNull { (it.attribute("rel") ?: "alternate") == rel }?.attribute("href")

    private fun item(
        node: Node,
        ns: String,
        base: String,
    ): ParsedItem {
        val guid = node.child(ns, "guid")
        val enclosure = node.all(ns, "enclosure").firstOrNull { it.attribute("url") != null }
        val media = enclosure?.let { it.attribute("url")!! to it.attribute("type") } ?: mediaContent(node)
        val link = node.child(ns, "link")?.text()
        val guidText = guid?.text()
        val permalink =
            guidText?.takeIf {
                guid.attribute("isPermaLink")?.lowercase() != "false" &&
                    (it.startsWith("http://") || it.startsWith("https://"))
            }
        val title = node.child(ns, "title")?.text() ?: node.child(NS.ITUNES, "title")?.text()
        val date = node.child(ns, "pubDate")?.text() ?: node.child(NS.DC, "date")?.text()
        return FeedParser.item(
            key = FeedParser.key(guidText, media?.first, link, title, date),
            title = title,
            content = node.child(NS.CONTENT, "encoded")?.text(),
            summaryHtml =
                node.child(ns, "description")?.text()?.takeIf { it.isNotBlank() }
                    ?: node.child(NS.ITUNES, "summary")?.text(),
            dateRaw = date,
            durationRaw = node.child(NS.ITUNES, "duration")?.text(),
            media = media,
            webUrl = link ?: permalink,
            artworkUrl =
                node.child(NS.ITUNES, "image")?.attribute("href")
                    ?: node.child(NS.MEDIA, "thumbnail")?.attribute("url"),
            base = base,
        )
    }

    /** `media:content` (or inside `media:group`): the largest audio, else the largest video. */
    private fun mediaContent(node: Node): Pair<String, String?>? {
        val candidates =
            node.all(NS.MEDIA, "content") + node.all(NS.MEDIA, "group").flatMap { it.all(NS.MEDIA, "content") }
        val playable =
            candidates.mapNotNull { content ->
                val url = content.attribute("url") ?: return@mapNotNull null
                val type = content.attribute("type")
                val kind = FeedParser.mediaKind(url, FeedParser.mime(type))
                if (kind == MediaKind.OTHER) return@mapNotNull null
                Triple(url to type, kind, content.attribute("fileSize")?.toLongOrNull() ?: 0L)
            }
        return (
            playable.filter { it.second == MediaKind.AUDIO }.maxByOrNull { it.third }
                ?: playable.filter { it.second == MediaKind.VIDEO }.maxByOrNull { it.third }
        )?.first
    }
}

/** Atom 1.0 (contracts/feed-format.md). */
internal object Atom {
    fun read(
        root: Node,
        base: String,
    ): ParsedFeed {
        val ns = if (root.ns == NS.ATOM) NS.ATOM else ""
        return FeedParser.feed(
            title = text(root.child(ns, "title")),
            author = root.child(ns, "author")?.child(ns, "name")?.text(),
            description = html(root.child(ns, "subtitle")),
            webUrl = link(root, ns, "alternate"),
            artworkUrl = root.child(ns, "logo")?.text() ?: root.child(ns, "icon")?.text(),
            newFeedUrl = root.child(NS.ITUNES, "new-feed-url")?.text(),
            items = root.items().map { entry(it, ns, base) },
            base = base,
        )
    }

    private fun entry(
        node: Node,
        ns: String,
        base: String,
    ): ParsedItem {
        val enclosure = node.all(ns, "link").firstOrNull { it.attribute("rel") == "enclosure" && it.attribute("href") != null }
        val alternate = link(node, ns, "alternate")
        val title = text(node.child(ns, "title"))
        val date = node.child(ns, "published")?.text() ?: node.child(ns, "updated")?.text()
        val content = node.child(ns, "content")?.takeIf { it.attribute("src") == null }
        val media = enclosure?.let { it.attribute("href")!! to it.attribute("type") }
        return FeedParser.item(
            key = FeedParser.key(node.child(ns, "id")?.text(), media?.first, alternate, title, date),
            title = title,
            content = html(content),
            summaryHtml = html(node.child(ns, "summary")),
            dateRaw = date,
            durationRaw =
                node
                    .all(NS.MEDIA, "content")
                    .firstNotNullOfOrNull { it.attribute("duration") } ?: node.child(NS.ITUNES, "duration")?.text(),
            media = media,
            webUrl = alternate,
            artworkUrl =
                node.child(NS.MEDIA, "thumbnail")?.attribute("url")
                    ?: node.child(NS.MEDIA, "group")?.child(NS.MEDIA, "thumbnail")?.attribute("url"),
            base = base,
        )
    }

    /** `link[rel=…]` (no `rel` means alternate). */
    private fun link(
        node: Node,
        ns: String,
        rel: String,
    ): String? =
        node.all(ns, "link").firstOrNull { (it.attribute("rel") ?: "alternate") == rel }?.attribute("href")
            ?: if (rel == "alternate") node.all(ns, "link").firstOrNull()?.attribute("href") else null

    /** A text construct as HTML: `html` as given, `xhtml` from its markup, `text` escaped. */
    private fun html(node: Node?): String? {
        node ?: return null
        return when (node.attribute("type")?.lowercase()) {
            "html", "text/html" -> node.text()
            "xhtml", "application/xhtml+xml" -> node.markup()
            else -> node.text().let(::escape)
        }.takeIf { it.isNotBlank() }
    }

    /** A text construct as plain text (titles). */
    private fun text(node: Node?): String? {
        node ?: return null
        return when (node.attribute("type")?.lowercase()) {
            "html", "text/html" -> node.text()
            "xhtml", "application/xhtml+xml" -> node.markup()
            else -> escape(node.text())
        }.takeIf { it.isNotBlank() }
    }

    private fun escape(text: String): String =
        buildString(text.length) {
            for (c in text) {
                when (c) {
                    '<' -> append("&lt;")
                    '>' -> append("&gt;")
                    '&' -> append("&amp;")
                    else -> append(c)
                }
            }
        }
}
