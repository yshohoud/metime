package app.metime.core.shows

import app.metime.core.logging.coreLog
import nl.adaptivity.xmlutil.EventType
import nl.adaptivity.xmlutil.XmlException
import nl.adaptivity.xmlutil.core.KtXmlReader
import okio.ByteString.Companion.encodeUtf8

/**
 * Reads RSS 2.0, RSS 1.0 and Atom 1.0 into a [ParsedFeed] (contracts/feed-format.md, research R2).
 * The same bytes give the same result on every platform: a pure-Kotlin pull reader, no DTD, no
 * entities but XML's five and numeric references (Constitution X), bounded text and depth. Every
 * field is validated and sanitised here (data-model.md Validation), so what comes out can be
 * stored as it is.
 */
object FeedParser {
    /** The most a feed may be (contracts/feed-fetch.md F1). */
    const val MAX_BYTES = 20L * 1_024 * 1_024

    /** Items read from one feed; enough for the 1,000 kept plus a margin (research R7). */
    internal const val MAX_ITEMS = 5_000

    /** Items whose media decide podcast or blog (contracts/feed-format.md "type"). */
    private const val TYPE_WINDOW = 20

    private const val MAX_DEPTH = 64
    private const val TEXT_CAP = 1_024 * 1_024
    private const val TITLE_MAX = 500
    private const val AUTHOR_MAX = 300
    private const val KEY_MAX = 1_000
    private const val MIME_MAX = 100

    /** What a response turned out to be. */
    sealed interface Result {
        data class Feed(
            val feed: ParsedFeed,
        ) : Result

        /** An HTML page: the feeds it announces (research R6), possibly none. */
        data class Page(
            val feeds: List<FoundFeed>,
        ) : Result

        data object NotAFeed : Result

        data object TooLarge : Result
    }

    /** Reads [bytes] fetched from [url]; relative addresses resolve against it. */
    fun read(
        bytes: ByteArray,
        url: String,
        contentType: String? = null,
    ): Result {
        if (bytes.size > MAX_BYTES) return Result.TooLarge
        val text = FeedText.decode(bytes)
        if (looksLikeHtml(text, contentType)) return Result.Page(FeedDiscovery.feeds(text, url))
        val root = Tree.build(FeedText.prepare(text)) ?: return Result.NotAFeed
        val feed =
            when {
                root.local == "rss" -> Rss.read(root, url)
                root.local == "RDF" -> Rss.read(root, url)
                root.local == "feed" && root.ns == NS.ATOM -> Atom.read(root, url)
                root.local == "feed" -> Atom.read(root, url) // Atom without its namespace (rare, old generators).
                root.local.equals("html", ignoreCase = true) -> return Result.Page(FeedDiscovery.feeds(text, url))
                else -> null
            } ?: return Result.NotAFeed
        return Result.Feed(feed)
    }

    private fun looksLikeHtml(
        text: String,
        contentType: String?,
    ): Boolean {
        val type = contentType?.lowercase().orEmpty()
        val head = text.take(1_024).trimStart().lowercase()
        if (head.startsWith("<?xml") || head.startsWith("<rss") || head.startsWith("<feed")) return false
        return type.startsWith("text/html") || head.startsWith("<!doctype html") || head.startsWith("<html")
    }

    /** Namespaces feeds use (compared in lower case; some feeds capitalise the iTunes one). */
    internal object NS {
        const val ATOM = "http://www.w3.org/2005/atom"
        const val ITUNES = "http://www.itunes.com/dtds/podcast-1.0.dtd"
        const val CONTENT = "http://purl.org/rss/1.0/modules/content/"
        const val MEDIA = "http://search.yahoo.com/mrss/"
        const val DC = "http://purl.org/dc/elements/1.1/"
        const val RSS1 = "http://purl.org/rss/1.0/"
        const val RDF = "http://www.w3.org/1999/02/22-rdf-syntax-ns#"
        const val GOOGLEPLAY = "http://www.google.com/schemas/play-podcasts/1.0"
    }

    /** An element of the document, kept only while its parent needs it. */
    internal class Node(
        val ns: String,
        val local: String,
        val attributes: Map<String, String>,
        val depth: Int,
    ) {
        /** Text and child elements in document order. */
        val parts = ArrayList<Any>(2)
        private var textLength = 0

        fun addText(text: String) {
            if (textLength >= TEXT_CAP) return
            val kept = text.take(TEXT_CAP - textLength)
            textLength += kept.length
            if (parts.lastOrNull() is StringBuilder) (parts.last() as StringBuilder).append(kept) else parts.add(StringBuilder(kept))
        }

        val children: List<Node> get() = parts.filterIsInstance<Node>()

        /** The element's own text (CDATA included), trimmed. */
        fun text(): String = parts.filterIsInstance<StringBuilder>().joinToString("").trim()

        /** Text and child markup in order: the HTML of an Atom `type="xhtml"` element. */
        fun markup(): String = buildString { parts.forEach { appendPart(this, it) } }.trim()

        private fun appendPart(
            out: StringBuilder,
            part: Any,
        ) {
            when (part) {
                is StringBuilder -> part.forEach { escapeText(out, it) }
                is Node -> {
                    out.append('<').append(part.local)
                    part.attributes.forEach { (name, value) ->
                        if (':' !in name) out.append(' ').append(name).append("=\"").append(escapeAttribute(value)).append('"')
                    }
                    out.append('>')
                    part.parts.forEach { appendPart(out, it) }
                    out.append("</").append(part.local).append('>')
                }
            }
        }

        fun child(
            ns: String,
            local: String,
        ): Node? = parts.firstOrNull { it is Node && it.ns == ns && it.local == local } as Node?

        fun all(
            ns: String,
            local: String,
        ): List<Node> = parts.filter { it is Node && it.ns == ns && it.local == local }.map { it as Node }

        fun attribute(name: String): String? = attributes[name]?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun escapeText(
        out: StringBuilder,
        c: Char,
    ) {
        when (c) {
            '<' -> out.append("&lt;")
            '>' -> out.append("&gt;")
            '&' -> out.append("&amp;")
            else -> out.append(c)
        }
    }

    private fun escapeAttribute(value: String): String =
        buildString { value.forEach { if (it == '"') append("&quot;") else escapeText(this, it) } }

    /**
     * Builds the document's tree, handing each finished item to [Tree.items] instead of keeping it
     * in its channel, so memory stays proportional to one item. Malformed XML after at least one
     * complete item keeps what was read (contracts/feed-format.md "Parsing").
     */
    internal class Tree private constructor() {
        val items = ArrayList<Node>()
        var root: Node? = null

        companion object {
            fun build(text: String): Node? {
                val tree = Tree()
                val stack = ArrayList<Node>()
                var skipDepth = -1
                val reader = KtXmlReader(text, false, true)
                try {
                    while (reader.hasNext()) {
                        when (reader.next()) {
                            EventType.START_ELEMENT -> {
                                if (skipDepth >= 0 || stack.size >= MAX_DEPTH) {
                                    if (skipDepth < 0) skipDepth = stack.size
                                    stack.add(Node("", "", emptyMap(), stack.size))
                                    continue
                                }
                                val attributes = LinkedHashMap<String, String>()
                                for (i in 0 until reader.attributeCount) {
                                    val ns = reader.getAttributeNamespace(i)
                                    val name = reader.getAttributeLocalName(i)
                                    attributes[if (ns.isEmpty()) name else "${ns.lowercase()}|$name"] =
                                        reader.getAttributeValue(i)
                                }
                                val node = Node(namespace(reader.namespaceURI, reader.prefix), reader.localName, attributes, stack.size)
                                if (stack.isEmpty()) tree.root = node else stack.last().parts.add(node)
                                stack.add(node)
                            }
                            EventType.END_ELEMENT -> {
                                val node = stack.removeAt(stack.lastIndex)
                                if (skipDepth >= 0) {
                                    if (stack.size <= skipDepth) skipDepth = -1
                                    continue
                                }
                                if (isItem(node) && stack.isNotEmpty()) {
                                    stack.last().parts.remove(node)
                                    if (tree.items.size < MAX_ITEMS) tree.items.add(node)
                                }
                            }
                            EventType.TEXT, EventType.CDSECT, EventType.ENTITY_REF, EventType.IGNORABLE_WHITESPACE ->
                                if (skipDepth < 0) stack.lastOrNull()?.addText(reader.text)
                            else -> Unit
                        }
                    }
                } catch (e: XmlException) {
                    // Broken: what was read before is kept when it holds an item.
                    if (!keepPartial(tree, e)) return null
                } catch (e: IllegalStateException) {
                    // xmlutil reports a document that ends mid-element ("Unexpected EOF") this way.
                    if (!keepPartial(tree, e)) return null
                }
                val root = tree.root ?: return null
                root.parts.add(ItemList(tree.items))
                return root
            }

            private fun keepPartial(
                tree: Tree,
                e: Exception,
            ): Boolean {
                coreLog.i { "Feed XML ended early (${e::class.simpleName}); ${tree.items.size} items read" }
                return tree.items.isNotEmpty()
            }

            private fun isItem(node: Node): Boolean =
                (node.local == "item" && (node.ns == "" || node.ns == NS.RSS1)) ||
                    (node.local == "entry" && (node.ns == NS.ATOM || node.ns == ""))

            /** The namespace in lower case; known prefixes stand in for a missing or misspelled one. */
            private fun namespace(
                uri: String,
                prefix: String,
            ): String {
                val lower = uri.lowercase()
                return when {
                    lower.isNotEmpty() && lower in KNOWN -> lower
                    prefix == "itunes" -> NS.ITUNES
                    prefix == "media" -> NS.MEDIA
                    prefix == "content" -> NS.CONTENT
                    prefix == "dc" -> NS.DC
                    prefix == "atom" -> NS.ATOM
                    else -> lower
                }
            }

            private val KNOWN = setOf(NS.ATOM, NS.ITUNES, NS.CONTENT, NS.MEDIA, NS.DC, NS.RSS1, NS.RDF)
        }
    }

    /** The items of a document, in order, attached to its root once read. */
    internal class ItemList(
        val items: List<Node>,
    )

    internal fun Node.items(): List<Node> = (parts.lastOrNull() as? ItemList)?.items.orEmpty()

    // ---- Shared field rules (data-model.md Validation) ----

    /** Plain text of a field that may hold HTML or references (titles, names). */
    internal fun plain(
        raw: String?,
        max: Int,
    ): String? {
        val text =
            raw?.takeIf { it.isNotBlank() }?.let {
                if ('<' in it || '&' in it) FeedContentSanitizer.plainText(it) else collapse(it)
            } ?: return null
        return text.take(max).trim().takeIf { it.isNotEmpty() }
    }

    private fun collapse(text: String): String =
        buildString(text.length) {
            var space = false
            for (c in text) {
                if (c.isWhitespace()) {
                    space = true
                } else if (c.code >= 0x20) {
                    if (space && isNotEmpty()) append(' ')
                    space = false
                    append(c)
                }
            }
        }

    internal fun author(raw: String?): String? = plain(raw, AUTHOR_MAX)

    internal fun title(raw: String?): String? = plain(raw, TITLE_MAX)

    /** An item's identity within its show (research R7): at most 1,000 characters, else hashed. */
    internal fun key(
        id: String?,
        enclosure: String?,
        link: String?,
        title: String?,
        date: String?,
    ): String {
        val raw = listOf(id, enclosure, link).firstNotNullOfOrNull { it?.trim()?.takeIf(String::isNotEmpty) }
        return when {
            raw == null -> "hash:" + ("${title.orEmpty()}\n${date.orEmpty()}").encodeUtf8().sha256().hex()
            raw.length > KEY_MAX -> "hash:" + raw.encodeUtf8().sha256().hex()
            else -> raw
        }
    }

    internal fun mime(raw: String?): String? = raw?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }?.take(MIME_MAX)

    /** Whether a file can play (contracts/feed-format.md "Playable media"). */
    internal fun mediaKind(
        url: String,
        mime: String?,
    ): MediaKind {
        val type = mime?.substringBefore(';')?.trim()
        if (type != null && type.isNotEmpty() && type != "application/octet-stream" && type != "binary/octet-stream") {
            return when {
                type.startsWith("audio/") -> MediaKind.AUDIO
                type in VIDEO_TYPES -> MediaKind.VIDEO
                type in HLS_TYPES -> MediaKind.AUDIO
                type.startsWith("video/") -> MediaKind.OTHER
                else -> byExtension(url)
            }
        }
        return byExtension(url)
    }

    private fun byExtension(url: String): MediaKind {
        val path =
            url
                .substringBefore('#')
                .substringBefore('?')
                .lowercase()
        val extension = path.substringAfterLast('/').substringAfterLast('.', "")
        return when (extension) {
            "mp3", "m4a", "aac", "ogg", "opus", "m3u8", "oga", "wav" -> MediaKind.AUDIO
            "mp4", "m4v", "mov" -> MediaKind.VIDEO
            else -> MediaKind.OTHER
        }
    }

    private val VIDEO_TYPES = setOf("video/mp4", "video/quicktime", "video/x-m4v", "video/m4v")
    private val HLS_TYPES = setOf("application/x-mpegurl", "application/vnd.apple.mpegurl", "audio/mpegurl")

    /** The show is a podcast when any of its newest items has a playable file. */
    internal fun typeOf(items: List<ParsedItem>): ShowType {
        val newest = items.sortedWith(displayOrder).take(TYPE_WINDOW)
        return if (newest.any { it.mediaKind == MediaKind.AUDIO || it.mediaKind == MediaKind.VIDEO }) {
            ShowType.PODCAST
        } else {
            ShowType.BLOG
        }
    }

    /** FR-030: newest first, undated after dated, in feed order. Stable, so equal dates keep feed order. */
    internal val displayOrder: Comparator<ParsedItem> =
        compareBy<ParsedItem> { it.publishedAt == null }.thenByDescending { it.publishedAt ?: 0L }

    /** Builds a validated item; [content] and [summaryHtml] are raw HTML from the feed. */
    @Suppress("LongParameterList") // The fields of one item, named at each call.
    internal fun item(
        key: String,
        title: String?,
        content: String?,
        summaryHtml: String?,
        dateRaw: String?,
        durationRaw: String?,
        media: Pair<String, String?>?,
        webUrl: String?,
        artworkUrl: String?,
        base: String,
    ): ParsedItem {
        val full = content?.takeIf { it.isNotBlank() }
        val body = full ?: summaryHtml?.takeIf { it.isNotBlank() }
        val sanitised = body?.let { FeedContentSanitizer.sanitize(it, base) }?.takeIf { it.isNotEmpty() }
        val summarySource = summaryHtml?.takeIf { it.isNotBlank() } ?: full
        val date = FeedDates.parse(dateRaw)
        val mediaUrl = media?.first?.let { FeedUrls.secure(it, base) }
        val mime = mime(media?.second)
        // No title: the start of its text, then its date, then "Untitled" (data-model.md feed_episode.title).
        val shownTitle =
            title(title)
                ?: FeedContentSanitizer.summary(summarySource)?.take(TITLE_FALLBACK)?.trim()
                ?: date?.let(FeedDates::isoDate)
                ?: UNTITLED
        return ParsedItem(
            key = key,
            title = shownTitle,
            summary = FeedContentSanitizer.summary(summarySource),
            content = sanitised,
            contentIsFull = full != null,
            publishedAt = date,
            durationSeconds = FeedDates.duration(durationRaw),
            mediaUrl = mediaUrl,
            mediaKind = mediaUrl?.let { mediaKind(it, mime) },
            mediaMime = mime,
            webUrl = FeedUrls.web(webUrl, base),
            artworkUrl = FeedUrls.secure(artworkUrl, base),
        )
    }

    /** An untitled item's title: the apps show its date instead when it has one (data-model.md). */
    const val UNTITLED = "Untitled"
    private const val TITLE_FALLBACK = 80

    /** A show's fields, validated; [description] is raw HTML. */
    @Suppress("LongParameterList") // The fields of a show, named at each call.
    internal fun feed(
        title: String?,
        author: String?,
        description: String?,
        webUrl: String?,
        artworkUrl: String?,
        newFeedUrl: String?,
        items: List<ParsedItem>,
        base: String,
    ): ParsedFeed {
        val unique = LinkedHashMap<String, ParsedItem>()
        items.forEach { unique.getOrPut(it.key) { it } }
        val kept = unique.values.toList()
        return ParsedFeed(
            type = typeOf(kept),
            title = title(title),
            author = author(author),
            description =
                description
                    ?.let { FeedContentSanitizer.sanitize(it, base, FeedContentSanitizer.DESCRIPTION_MAX) }
                    ?.takeIf { it.isNotEmpty() },
            webUrl = FeedUrls.web(webUrl, base),
            artworkUrl = FeedUrls.secure(artworkUrl, base),
            newFeedUrl = newFeedUrl?.let { FeedUrls.resolve(it, base) }?.let(FeedUrls::https),
            items = kept,
        )
    }
}
