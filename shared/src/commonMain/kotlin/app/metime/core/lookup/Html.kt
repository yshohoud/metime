package app.metime.core.lookup

/**
 * A small, tolerant reader for the parts of a web page the details lookup needs: meta tags, the
 * title, JSON-LD and paragraph text (research.md R6). It never runs anything; everything it
 * returns is still untrusted text.
 *
 * Every scan is linear: plain index searches, never backtracking patterns, because pages are
 * untrusted and up to 2 MB (feature 003 review H3; [HtmlScanner]). Head items are looked for in the
 * first [HEAD_LIMIT] characters only.
 */
internal object Html {
    private const val HEAD_LIMIT = 512 * 1_024
    private const val SNIFF_BYTES = 2_048
    private const val BYTE_MASK = 0xFF
    private const val MAX_CODE_POINT = 0x10FFFF
    private const val SUPPLEMENTARY_START = 0x10000
    private const val HIGH_SURROGATE_START = 0xD800
    private const val SURROGATE_END = 0xDFFF
    private const val LOW_SURROGATE_START = 0xDC00
    private const val SURROGATE_BITS = 10
    private const val SURROGATE_MASK = 0x3FF
    private const val HEX = 16
    private const val DECIMAL = 10
    private const val ENTITY_MAX = 12

    private val namedEntities =
        mapOf("lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ", "amp" to "&")
    private val charsetPattern = Regex("charset\\s*=\\s*[\"']?([A-Za-z0-9_-]{1,40})", RegexOption.IGNORE_CASE)

    /** Decodes [bytes] using the charset from [contentType] or the page's own meta, UTF-8 by default. */
    fun decode(
        bytes: ByteArray,
        contentType: String?,
    ): String {
        val declared =
            contentType?.let { charsetPattern.find(it.take(SNIFF_BYTES))?.groupValues?.get(1) }
                ?: charsetPattern
                    .find(
                        bytes.copyOf(minOf(bytes.size, SNIFF_BYTES)).decodeToString(),
                    )?.groupValues
                    ?.get(1)
        return when (declared?.lowercase()) {
            "iso-8859-1", "latin1", "latin-1", "windows-1252", "cp1252", "us-ascii" ->
                buildString(bytes.size) { bytes.forEach { append((it.toInt() and BYTE_MASK).toChar()) } }
            else -> bytes.decodeToString()
        }
    }

    /** Every `<meta>` tag's attributes in the page's head part, lower-cased names. */
    fun metas(html: String): List<Map<String, String>> = HtmlScanner.tags(html.take(HEAD_LIMIT), "meta").toList()

    /** The content of the first meta tag whose property or name is one of [keys], in that order. */
    fun meta(
        metas: List<Map<String, String>>,
        vararg keys: String,
    ): String? =
        keys.firstNotNullOfOrNull { key ->
            metas.firstOrNull { (it["property"] ?: it["name"])?.equals(key, ignoreCase = true) == true }?.get("content")
        }

    fun title(html: String): String? = HtmlScanner.element(html.take(HEAD_LIMIT), "title", 0)?.body

    /** The page's first `<h1>`, as it's written (tags inside are removed by the caller). */
    fun heading(html: String): String? = HtmlScanner.element(html.take(HEAD_LIMIT), "h1", 0)?.body

    /** The bodies of `<script type="application/ld+json">` blocks in the head part. */
    fun jsonLd(html: String): List<String> {
        val head = html.take(HEAD_LIMIT)
        val out = mutableListOf<String>()
        var found = HtmlScanner.element(head, "script", 0)
        while (found != null) {
            if ("ld+json" in found.openTag.lowercase()) out += found.body
            found = HtmlScanner.element(head, "script", found.after)
        }
        return out
    }

    /** Visible text: scripts and styles removed, tags removed, entities decoded. */
    fun text(fragment: String): String = decodeEntities(HtmlScanner.stripTags(HtmlScanner.stripBlocks(fragment)))

    /** Words of the page's article, or of its paragraphs when it has no `<article>`. */
    fun wordCount(html: String): Long {
        val body = HtmlScanner.stripBlocks(html)
        val source = HtmlScanner.element(body, "article", 0)?.body ?: paragraphs(body)
        return countWords(text(source))
    }

    /** The text of every `<p>…</p>`, each end tag found once by scanning forward (linear). */
    private fun paragraphs(html: String): String {
        val out = StringBuilder()
        var found = HtmlScanner.element(html, "p", 0)
        while (found != null) {
            out.append(found.body).append(' ')
            found = HtmlScanner.element(html, "p", found.after)
        }
        return out.toString()
    }

    private fun countWords(text: String): Long {
        var words = 0L
        var inWord = false
        for (c in text) {
            if (c.isWhitespace()) {
                inWord = false
            } else if (!inWord) {
                inWord = true
                words++
            }
        }
        return words
    }

    /** Decodes character references in one pass, so `&amp;lt;` stays `&lt;`. */
    fun decodeEntities(text: String): String {
        if ('&' !in text) return text
        val out = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            // Only the next few characters are searched, so text full of "&" stays linear (re-review M1).
            val semicolon = if (text[i] == '&') semicolonNear(text, i) else null
            val decoded = semicolon?.let { entity(text.substring(i + 1, it)) }
            if (semicolon != null && decoded != null) {
                out.append(decoded)
                i = semicolon + 1
            } else {
                out.append(text[i])
                i++
            }
        }
        return out.toString()
    }

    /** The `;` ending a reference that starts at [amp], looked for within [ENTITY_MAX] characters only. */
    private fun semicolonNear(
        text: String,
        amp: Int,
    ): Int? {
        val limit = minOf(text.length, amp + ENTITY_MAX + 1)
        for (j in amp + 2 until limit) if (text[j] == ';') return j
        return null
    }

    private fun entity(name: String): String? {
        if (!name.startsWith("#")) return namedEntities[name.lowercase()]
        val code =
            if (name.startsWith("#x") ||
                name.startsWith("#X")
            ) {
                name.drop(2).toIntOrNull(HEX)
            } else {
                name.drop(1).toIntOrNull(DECIMAL)
            }
        return code?.takeIf { it in 1..MAX_CODE_POINT && it !in HIGH_SURROGATE_START..SURROGATE_END }?.let(
            ::codePointToString,
        )
    }

    private fun codePointToString(code: Int): String =
        if (code < SUPPLEMENTARY_START) {
            code.toChar().toString()
        } else {
            val offset = code - SUPPLEMENTARY_START
            charArrayOf(
                (HIGH_SURROGATE_START + (offset shr SURROGATE_BITS)).toChar(),
                (LOW_SURROGATE_START + (offset and SURROGATE_MASK)).toChar(),
            ).concatToString()
        }
}
