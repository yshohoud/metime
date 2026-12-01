package app.metime.core.capture

/**
 * Outgoing-link wrappers (FR-026, research.md R3): apps wrap links they send people to in their
 * own address, with the real link as a query parameter. That link is read on the device; the
 * wrapper is never contacted. Wrappers that don't carry the target (`t.co`) are left as shared.
 */
internal object Wrappers {
    /** At most this many wrappers inside each other are unwrapped. */
    private const val MAX_DEPTH = 3
    private const val HEX = 16
    private const val ESCAPE_LENGTH = 3

    /** A wrapper: its host, the path it uses (null for any) and the parameters holding the target, in order. */
    private class Wrapper(
        val host: String,
        val path: String?,
        val params: List<String>,
    )

    private val known =
        listOf(
            Wrapper("l.facebook.com", "/l.php", listOf("u")),
            Wrapper("lm.facebook.com", "/l.php", listOf("u")),
            Wrapper("l.instagram.com", null, listOf("u")),
            Wrapper("l.threads.net", null, listOf("u")),
            Wrapper("l.threads.com", null, listOf("u")),
            Wrapper("www.google.com", "/url", listOf("q", "url")),
            Wrapper("google.com", "/url", listOf("q", "url")),
            Wrapper("out.reddit.com", null, listOf("url")),
        )

    /** The real link inside [url] if it's a known wrapper with a readable http(s) target, else [url]. */
    fun unwrap(url: String): String {
        var current = url
        repeat(MAX_DEPTH) { current = target(current) ?: return current }
        return current
    }

    private fun target(url: String): String? {
        val parts = LinkNormalizer.parse(url) ?: return null
        val wrapper =
            known.firstOrNull { it.host == parts.host.lowercase() && (it.path == null || it.path == parts.path) }
                ?: return null
        val values = parts.query.associate { it.substringBefore('=') to it.substringAfter('=', "") }
        return wrapper.params
            .firstNotNullOfOrNull { values[it]?.takeIf(String::isNotEmpty) }
            ?.let(::percentDecode)
            ?.trim()
            ?.takeIf { it.startsWith("https://", ignoreCase = true) || it.startsWith("http://", ignoreCase = true) }
    }

    /** Decodes %XX escapes as UTF-8; anything malformed is kept as written. */
    private fun percentDecode(text: String): String {
        val bytes = ArrayList<Byte>(text.length)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val code =
                if (c == '%' &&
                    i + 2 <= text.lastIndex
                ) {
                    text.substring(i + 1, i + ESCAPE_LENGTH).toIntOrNull(HEX)
                } else {
                    null
                }
            if (code != null) {
                bytes += code.toByte()
                i += ESCAPE_LENGTH
            } else {
                c.toString().encodeToByteArray().forEach { bytes += it }
                i++
            }
        }
        return bytes.toByteArray().decodeToString()
    }
}
