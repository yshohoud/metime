package app.metime.core.shows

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

    private const val TITLE_MAX = 500
    private const val AUTHOR_MAX = 300
    private const val KEY_MAX = 1_000
    private const val MIME_MAX = 100

    /** How much of a response is looked at to tell HTML from XML. */
    private const val SNIFF_CHARS = 1_024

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
        val root = FeedTree.build(FeedText.prepare(text)) ?: return Result.NotAFeed
        if (root.local.equals("html", ignoreCase = true)) return Result.Page(FeedDiscovery.feeds(text, url))
        val feed =
            when (root.local) {
                "rss", "RDF" -> Rss.read(root, url)
                // Atom, with or without its namespace (rare, old generators).
                "feed" -> Atom.read(root, url)
                else -> null
            }
        return feed?.let { Result.Feed(if (root.isPartial()) it.copy(partial = true) else it) } ?: Result.NotAFeed
    }

    private fun looksLikeHtml(
        text: String,
        contentType: String?,
    ): Boolean {
        val type = contentType?.lowercase().orEmpty()
        val head = text.take(SNIFF_CHARS).trimStart().lowercase()
        if (head.startsWith("<?xml") || head.startsWith("<rss") || head.startsWith("<feed")) return false
        return type.startsWith("text/html") || head.startsWith("<!doctype html") || head.startsWith("<html")
    }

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
                } else if (c >= ' ') {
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

    internal fun mime(raw: String?): String? =
        raw
            ?.trim()
            ?.lowercase()
            ?.takeIf { it.isNotEmpty() }
            ?.take(MIME_MAX)

    /** Whether a file can play (contracts/feed-format.md "Playable media"). */
    internal fun mediaKind(
        url: String,
        mime: String?,
    ): MediaKind {
        val type = mime?.substringBefore(';')?.trim()
        if (!type.isNullOrEmpty() && type !in OCTET_STREAM) {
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

    private val OCTET_STREAM = setOf("application/octet-stream", "binary/octet-stream")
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
            artworkUrl = FeedUrls.picture(artworkUrl, base),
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
            artworkUrl = FeedUrls.picture(artworkUrl, base),
            newFeedUrl = newFeedUrl?.let { FeedUrls.resolve(it, base) }?.let(FeedUrls::https),
            items = kept,
        )
    }
}
