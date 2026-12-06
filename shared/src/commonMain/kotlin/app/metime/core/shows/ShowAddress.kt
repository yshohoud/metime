package app.metime.core.shows

import app.metime.core.capture.LinkNormalizer

/** An address typed or pasted to add a show (FR-010, research R4, R5). */
internal object ShowAddress {
    sealed interface Parsed {
        /** An https feed address with no user or password in it, and any credentials it held. */
        data class Ok(
            val url: String,
            val credentials: Credentials?,
        ) : Parsed

        data object NotWebAddress : Parsed

        data object Insecure : Parsed
    }

    private const val ESCAPE_LENGTH = 3
    private const val HEX = 16

    private val scheme = Regex("^[A-Za-z][A-Za-z0-9+.-]*:")

    // A single-pass scanner: one branch per construct, each character looked at once.
    @Suppress("CyclomaticComplexMethod", "NestedBlockDepth", "ReturnCount")
    fun parse(raw: String): Parsed {
        var text = raw.trim().takeIf { it.isNotEmpty() && it.length <= FeedUrls.URL_MAX } ?: return Parsed.NotWebAddress
        if (text.any { it.isWhitespace() }) return Parsed.NotWebAddress
        // "feed://" and "podcast://" are how some sites link to a feed.
        for (alias in listOf("feed://", "feed:", "podcast://", "pcast://", "itpc://")) {
            if (text.startsWith(alias, ignoreCase = true)) {
                text = text.substring(alias.length).let { if (scheme.containsMatchIn(it)) it else "https://$it" }
                break
            }
        }
        if (!scheme.containsMatchIn(text)) text = "https://$text"
        val parts = LinkNormalizer.parse(text) ?: return Parsed.NotWebAddress
        if (parts.scheme != "http" && parts.scheme != "https") return Parsed.Insecure
        if ('.' !in parts.host && !parts.host.startsWith("[")) return Parsed.NotWebAddress
        val credentials =
            parts.userInfo?.let { info ->
                Credentials(decode(info.substringBefore(':')), decode(info.substringAfter(':', "")))
            }
        val clean = parts.copy(userInfo = null).format()
        val secure = FeedUrls.https(clean) ?: return Parsed.Insecure
        return Parsed.Ok(secure, credentials?.takeIf { it.username.isNotEmpty() })
    }

    private fun isHex(c: Char) = c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'

    /** The byte of the `%XX` at [i], or null when it isn't two hex digits (`%+1` isn't). */
    private fun escapeAt(
        text: String,
        i: Int,
    ): Int? {
        if (i + 2 > text.lastIndex || !isHex(text[i + 1]) || !isHex(text[i + 2])) return null
        return text.substring(i + 1, i + ESCAPE_LENGTH).toInt(HEX)
    }

    /** Percent-decoding of a user or password in an address. */
    private fun decode(text: String): String {
        if ('%' !in text) return text
        val bytes = ArrayList<Byte>(text.length)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val hex = if (c == '%') escapeAt(text, i) else null
            if (hex != null) {
                bytes += hex.toByte()
                i += ESCAPE_LENGTH
            } else {
                c.toString().encodeToByteArray().forEach { bytes += it }
                i++
            }
        }
        return bytes.toByteArray().decodeToString()
    }
}
