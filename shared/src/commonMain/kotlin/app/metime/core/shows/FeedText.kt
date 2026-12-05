@file:Suppress("MagicNumber") // Byte-order marks, encodings' byte ranges and XML's character ranges are data.

package app.metime.core.shows

/**
 * Turning a feed's bytes into text the XML reader can take safely (contracts/feed-format.md
 * "Parsing", research R2, Constitution X). Everything here is a single linear pass: feeds are
 * untrusted and up to 20 MB.
 */
internal object FeedText {
    private const val BYTE_MASK = 0xFF
    private const val DECLARATION_BYTES = 512
    private const val ENTITY_MAX = 32
    private const val BOM = '\uFEFF'

    /**
     * Decodes [bytes]: a byte-order mark, else the XML declaration's encoding, else UTF-8.
     * Single pass: its branches are the grammar.
     */
    @Suppress("CyclomaticComplexMethod")
    fun decode(bytes: ByteArray): String {
        val b0 = bytes.getOrNull(0)?.toInt()?.and(BYTE_MASK)
        val b1 = bytes.getOrNull(1)?.toInt()?.and(BYTE_MASK)
        val b2 = bytes.getOrNull(2)?.toInt()?.and(BYTE_MASK)
        return when {
            b0 == 0xEF && b1 == 0xBB && b2 == 0xBF -> bytes.decodeToString(3, bytes.size)
            b0 == 0xFE && b1 == 0xFF -> utf16(bytes, 2, bigEndian = true)
            b0 == 0xFF && b1 == 0xFE -> utf16(bytes, 2, bigEndian = false)
            // "<?" in UTF-16 without a mark.
            b0 == 0x00 && b1 == 0x3C -> utf16(bytes, 0, bigEndian = true)
            b0 == 0x3C && b1 == 0x00 -> utf16(bytes, 0, bigEndian = false)
            else ->
                when (declaredEncoding(bytes)) {
                    "iso-8859-1", "latin1", "latin-1", "iso8859-1", "us-ascii", "ascii" -> latin1(bytes)
                    "windows-1252", "cp1252", "win-1252" -> windows1252(bytes)
                    else -> bytes.decodeToString()
                }
        }.removePrefix(BOM.toString())
    }

    private fun declaredEncoding(bytes: ByteArray): String? {
        val head = latin1(bytes.copyOf(minOf(bytes.size, DECLARATION_BYTES)))
        val declaration = head.substringBefore("?>", "").takeIf { head.trimStart().startsWith("<?xml") } ?: return null
        val at = declaration.indexOf("encoding")
        if (at < 0) return null
        val rest =
            declaration
                .substring(at + "encoding".length)
                .trimStart()
                .removePrefix("=")
                .trimStart()
        val quote = rest.firstOrNull()?.takeIf { it == '"' || it == '\'' } ?: return null
        return rest
            .drop(1)
            .substringBefore(quote)
            .trim()
            .lowercase()
    }

    private fun latin1(bytes: ByteArray): String =
        buildString(bytes.size) { bytes.forEach { append((it.toInt() and BYTE_MASK).toChar()) } }

    private fun windows1252(bytes: ByteArray): String =
        buildString(bytes.size) {
            for (byte in bytes) {
                val value = byte.toInt() and BYTE_MASK
                append(if (value in 0x80..0x9F) WINDOWS_1252[value - 0x80] else value.toChar())
            }
        }

    private fun utf16(
        bytes: ByteArray,
        start: Int,
        bigEndian: Boolean,
    ): String =
        buildString((bytes.size - start) / 2) {
            var i = start
            while (i + 1 < bytes.size) {
                val hi = bytes[if (bigEndian) i else i + 1].toInt() and BYTE_MASK
                val lo = bytes[if (bigEndian) i + 1 else i].toInt() and BYTE_MASK
                append(((hi shl 8) or lo).toChar())
                i += 2
            }
        }

    /**
     * Makes the document safe and regular for a strict XML reader, in one pass:
     * - the DOCTYPE, with any internal subset, is removed: no DTD, no entity declarations, so no
     *   external entities and no "billion laughs" (Constitution X);
     * - HTML named entities (`&nbsp;`, `&rsquo;`) become numeric references; unknown names and bare
     *   `&` become `&amp;`, as browsers read them. CDATA sections, comments and processing
     *   instructions are left as they are, each read to its own end as the XML reader reads it (a
     *   `<![CDATA[` inside `<?…?>` must not hide a DOCTYPE from this pass: stage 1 review).
     * Single pass: its branches are the grammar.
     */
    @Suppress("CyclomaticComplexMethod", "NestedBlockDepth")
    fun prepare(text: String): String {
        val out = StringBuilder(text.length + text.length / 64)
        var i = 0
        val n = text.length
        while (i < n) {
            val c = text[i]
            when {
                c == '<' && text.startsWith("<?", i) -> {
                    val end = text.indexOf("?>", i + 2).let { if (it < 0) n else it + 2 }
                    out.append(text, i, end)
                    i = end
                }
                c == '<' && text.startsWith("<![CDATA[", i) -> {
                    val end = text.indexOf("]]>", i + 9).let { if (it < 0) n else it + 3 }
                    out.append(text, i, end)
                    i = end
                }
                c == '<' && text.startsWith("<!--", i) -> {
                    val end = text.indexOf("-->", i + 4).let { if (it < 0) n else it + 3 }
                    out.append(text, i, end)
                    i = end
                }
                c == '<' && text.regionMatches(i, "<!DOCTYPE", 0, 9, ignoreCase = true) -> i = afterDoctype(text, i)
                // Any other declaration (an ENTITY outside a DOCTYPE) is dropped too.
                c == '<' && text.regionMatches(i, "<!ENTITY", 0, 8, ignoreCase = true) ->
                    i = text.indexOf('>', i).let { if (it < 0) n else it + 1 }
                c == '&' -> i = reference(text, i, out)
                else -> {
                    out.append(c)
                    i++
                }
            }
        }
        return out.toString()
    }

    /** The index after a DOCTYPE starting at [start], skipping an internal subset in brackets. */
    private fun afterDoctype(
        text: String,
        start: Int,
    ): Int {
        var i = start + 9
        var inSubset = false
        var quote: Char? = null
        while (i < text.length) {
            val c = text[i]
            when {
                quote != null -> if (c == quote) quote = null
                c == '"' || c == '\'' -> quote = c
                c == '[' -> inSubset = true
                c == ']' -> inSubset = false
                c == '>' && !inSubset -> return i + 1
            }
            i++
        }
        return text.length
    }

    /** Appends the reference starting at [amp] in its safe form; returns the index after it. */
    private fun reference(
        text: String,
        amp: Int,
        out: StringBuilder,
    ): Int {
        val limit = minOf(text.length, amp + ENTITY_MAX)
        var j = amp + 1
        while (j < limit && (text[j].isLetterOrDigit() || text[j] == '#')) j++
        if (j >= text.length || text[j] != ';' || j == amp + 1) {
            out.append("&amp;")
            return amp + 1
        }
        val name = text.substring(amp + 1, j)
        when {
            name in XML_ENTITIES -> out.append('&').append(name).append(';')
            name.startsWith("#") -> {
                val code = numericReference(name)
                if (code !=
                    null
                ) {
                    out.append("&#").append(code).append(';')
                } else {
                    out.append("&amp;").append(name).append(';')
                }
            }
            else -> {
                val code = HtmlEntities.codePoint(name)
                if (code !=
                    null
                ) {
                    out.append("&#").append(code).append(';')
                } else {
                    out.append("&amp;").append(name).append(';')
                }
            }
        }
        return j + 1
    }

    /** A numeric reference's code point when XML allows it (no NUL, no surrogates, at most U+10FFFF). */
    private fun numericReference(name: String): Int? {
        val code =
            if (name.startsWith("#x") ||
                name.startsWith("#X")
            ) {
                name.drop(2).toIntOrNull(HEX)
            } else {
                name.drop(1).toIntOrNull()
            }
        return code?.takeIf { isXmlChar(it) }
    }

    fun isXmlChar(code: Int): Boolean =
        code == 0x9 ||
            code == 0xA ||
            code == 0xD ||
            code in 0x20..0xD7FF ||
            code in 0xE000..0xFFFD ||
            code in 0x10000..0x10FFFF

    private const val HEX = 16
    private val XML_ENTITIES = setOf("amp", "lt", "gt", "quot", "apos")

    /** Windows-1252's characters for bytes 0x80–0x9F (unassigned ones as U+FFFD). */
    private val WINDOWS_1252 =
        charArrayOf(
            '\u20AC',
            '\uFFFD',
            '\u201A',
            '\u0192',
            '\u201E',
            '\u2026',
            '\u2020',
            '\u2021',
            '\u02C6',
            '\u2030',
            '\u0160',
            '\u2039',
            '\u0152',
            '\uFFFD',
            '\u017D',
            '\uFFFD',
            '\uFFFD',
            '\u2018',
            '\u2019',
            '\u201C',
            '\u201D',
            '\u2022',
            '\u2013',
            '\u2014',
            '\u02DC',
            '\u2122',
            '\u0161',
            '\u203A',
            '\u0153',
            '\uFFFD',
            '\u017E',
            '\u0178',
        )
}

/** HTML named character references used in feeds (contracts/feed-format.md "HTML entity table"). */
internal object HtmlEntities {
    fun codePoint(name: String): Int? =
        HTML_ENTITY_TABLE[name] ?: HTML_ENTITY_TABLE[name.lowercase()]?.takeIf { name.lowercase() in CASE_FREE }

    /**
     * Decodes named and numeric references in one pass, so `&amp;lt;` stays `&lt;`.
     * Single pass: its branches are the grammar.
     */
    @Suppress("CyclomaticComplexMethod")
    fun decode(text: String): String {
        if ('&' !in text) return text
        val out = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c != '&') {
                out.append(c)
                i++
                continue
            }
            var j = i + 1
            val limit = minOf(text.length, i + 32)
            while (j < limit && (text[j].isLetterOrDigit() || text[j] == '#')) j++
            val name = if (j < text.length && text[j] == ';' && j > i + 1) text.substring(i + 1, j) else null
            val code =
                when {
                    name == null -> null
                    name.startsWith("#x") || name.startsWith("#X") -> name.drop(2).toIntOrNull(16)
                    name.startsWith("#") -> name.drop(1).toIntOrNull()
                    name in BASIC -> BASIC[name]
                    else -> codePoint(name)
                }?.takeIf { it != 0 && FeedText.isXmlChar(it) }
            if (code != null) {
                appendCodePoint(out, code)
                i = j + 1
            } else {
                out.append(c)
                i++
            }
        }
        return out.toString()
    }

    fun appendCodePoint(
        out: StringBuilder,
        code: Int,
    ) {
        if (code < 0x10000) {
            out.append(code.toChar())
        } else {
            val offset = code - 0x10000
            out.append((0xD800 + (offset shr 10)).toChar())
            out.append((0xDC00 + (offset and 0x3FF)).toChar())
        }
    }

    private val BASIC = mapOf("amp" to 38, "lt" to 60, "gt" to 62, "quot" to 34, "apos" to 39)

    /** Names browsers accept in any case (the common ones written in capitals by some CMSs). */
    private val CASE_FREE = setOf("nbsp", "copy", "reg", "amp", "quot")
}
