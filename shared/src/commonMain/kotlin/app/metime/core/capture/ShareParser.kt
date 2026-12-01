package app.metime.core.capture

import app.metime.core.library.model.Validation

/**
 * Pulls the item's link, initial title and the rest of the shared text out of a share (FR-003,
 * FR-004, FR-009, research.md R3). Everything shared is untrusted (Constitution X).
 */
object ShareParser {
    const val MAX_LINK_LENGTH = 2_048
    private const val TITLE_LINE_MIN = 3
    private const val TITLE_LINE_MAX = 300
    private const val ESCAPE_LENGTH = 3
    private const val HEX = 16

    private val webLink = Regex("(?i)\\bhttps?://[^\\s<>\"'\\u00A0\\u3000]+")
    private val otherScheme = Regex("(?i)\\b[a-z][a-z0-9+.-]*://\\S+|\\b(?:javascript|vbscript|data|file):\\S+")
    private const val TRAILING = ".,;:!?'\""
    private val unsafeChars = Regex("[\\p{Cc}\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069]")

    fun parse(payload: SharePayload): ShareParse {
        val fromUrl = payload.url?.trim()?.takeIf { webLink.matchEntire(it) != null }
        val raw = fromUrl ?: payload.text?.let { text -> webLink.find(text)?.let { trimLink(it.value) } }
        // The real link inside an app's outgoing-link wrapper, read on the device (FR-026).
        val link = raw?.let(Wrappers::unwrap)
        val problem = if (link == null) missingLink(payload) else problemWith(link)
        if (raw == null || link == null || problem != null) return problem ?: ShareParse.NoLink
        val url = LinkNormalizer.normalize(link)
        val rest =
            payload.text
                ?.let { if (fromUrl == null) it.replaceFirst(raw, "") else it }
                ?.replace("\u0000", "")
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let { limit(it, Validation.SHARED_TEXT_MAX) }
        val readable = readable(url)
        val title = titleFrom(payload.subject) ?: rest?.let(::titleLine) ?: readable
        return ShareParse.Link(ParsedLink(url = url, title = title, readableTitle = readable, sharedText = rest))
    }

    /** No web link: unsupported if something else that looks like a link was shared, else nothing. */
    private fun missingLink(payload: SharePayload): ShareParse =
        if (listOfNotNull(payload.url, payload.text).any { otherScheme.containsMatchIn(it) }) {
            ShareParse.Unsupported(LinkProblem.NOT_WEB)
        } else {
            ShareParse.NoLink
        }

    /** Why [raw] can't be saved, or null when it can (Constitution X). */
    private fun problemWith(raw: String): ShareParse? {
        val parts = LinkNormalizer.parse(raw)
        return when {
            raw.length > MAX_LINK_LENGTH -> ShareParse.Unsupported(LinkProblem.TOO_LONG)
            parts == null || parts.userInfo != null -> ShareParse.Unsupported(LinkProblem.MALFORMED)
            !Validation.isAllowedUrl(LinkNormalizer.normalize(raw)) -> ShareParse.Unsupported(LinkProblem.MALFORMED)
            else -> null
        }
    }

    /** Drops punctuation that ends a sentence rather than the link, keeping balanced brackets. */
    private fun trimLink(found: String): String {
        var link = found
        while (link.isNotEmpty()) {
            val last = link.last()
            link =
                when {
                    last in TRAILING -> link.dropLast(1)
                    last == ')' && link.count { it == ')' } > link.count { it == '(' } -> link.dropLast(1)
                    last == ']' && link.count { it == ']' } > link.count { it == '[' } -> link.dropLast(1)
                    else -> return link
                }
        }
        return link
    }

    /**
     * A link [parse] already worked out and the inbox stored (normalised, unwrapped, with the rest of
     * the text in [sharedText]), made into a [ParsedLink] again without looking for a link anew.
     */
    fun stored(
        url: String,
        sharedText: String?,
        subject: String?,
    ): ParsedLink {
        val readable = readable(url)
        val title = titleFrom(subject) ?: sharedText?.let(::titleLine) ?: readable
        return ParsedLink(url = url, title = title, readableTitle = readable, sharedText = sharedText)
    }

    private fun titleFrom(subject: String?): String? =
        subject?.let(::clean)?.takeIf { it.isNotEmpty() && webLink.matchEntire(it) == null }

    private fun titleLine(text: String): String? =
        text
            .lineSequence()
            .map(::clean)
            .firstOrNull { it.length in TITLE_LINE_MIN..TITLE_LINE_MAX && "://" !in it }

    /** Plain, single-line title text within the library's limit. */
    fun clean(text: String): String =
        limit(
            text
                .replace(unsafeChars, " ")
                .replace(Regex("\\s+"), " ")
                .trim(),
            Validation.TITLE_MAX,
        ).trim()

    /** `host/path` with `www.` dropped and the path decoded: "example.com/articles/slow mornings". */
    fun readable(url: String): String {
        val parts = LinkNormalizer.parse(url) ?: return limit(url, Validation.TITLE_MAX)
        val path = percentDecode(parts.path).trimEnd('/')
        return clean(parts.host.removePrefix("www.") + path)
    }

    /** At most [max] characters, not splitting a surrogate pair. */
    internal fun limit(
        text: String,
        max: Int,
    ): String {
        if (Validation.codePoints(text) <= max) return text
        var count = 0
        var i = 0
        while (i < text.length && count < max) {
            i += if (text[i].isHighSurrogate() && i + 1 < text.length) 2 else 1
            count++
        }
        return text.substring(0, i)
    }

    private fun percentDecode(text: String): String {
        if ('%' !in text) return text
        val bytes = mutableListOf<Byte>()
        val out = StringBuilder()
        var i = 0

        fun flush() {
            if (bytes.isNotEmpty()) {
                out.append(bytes.toByteArray().decodeToString())
                bytes.clear()
            }
        }
        while (i < text.length) {
            val hex =
                if (text[i] == '%' &&
                    i + 2 < text.length
                ) {
                    text.substring(i + 1, i + ESCAPE_LENGTH).toIntOrNull(HEX)
                } else {
                    null
                }
            if (hex != null) {
                bytes += hex.toByte()
                i += ESCAPE_LENGTH
            } else {
                flush()
                out.append(text[i])
                i++
            }
        }
        flush()
        return out.toString()
    }
}
