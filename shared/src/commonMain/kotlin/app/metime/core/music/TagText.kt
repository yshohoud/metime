package app.metime.core.music

/**
 * Tag text is untrusted (research R8, Constitution X): composed (NFC), stripped of control and
 * direction-override characters, its runs of spaces collapsed, trimmed and cut to
 * [MUSIC_TEXT_MAX] characters. Empty after cleaning counts as missing.
 */
object TagText {
    /** Longest title, artist, album or genre kept (data-model.md music_track.title). */
    const val MUSIC_TEXT_MAX = 500

    fun clean(
        raw: String?,
        max: Int = MUSIC_TEXT_MAX,
    ): String? {
        if (raw.isNullOrEmpty()) return null
        val out = StringBuilder(raw.length)
        var pendingSpace = false
        for (char in composed(raw)) {
            when {
                char.isWhitespace() -> pendingSpace = out.isNotEmpty()
                isRemoved(char) -> Unit
                else -> {
                    if (pendingSpace) out.append(' ')
                    pendingSpace = false
                    out.append(char)
                }
            }
        }
        if (out.isEmpty()) return null
        if (out.length <= max) return out.toString()
        // Never cut between the two halves of a character outside the basic plane.
        val end = if (out[max - 1].isHighSurrogate()) max - 1 else max
        return out.substring(0, end).trimEnd()
    }

    private fun isRemoved(char: Char): Boolean =
        char.isISOControl() ||
            char in '\u202A'..'\u202E' ||
            char in '\u2066'..'\u2069' ||
            char == '\uFEFF'

    /** Unicode NFC, from each platform's own normaliser. */
    private fun composed(text: String): String = composeUnicode(text)
}

/** The platform's Unicode NFC normalisation. */
internal expect fun composeUnicode(text: String): String
