package app.metime.core.open

/**
 * Putting values into embed pages safely (research R8, contracts/embed-bridge.md): every value is
 * validated by its profile first, then escaped for where it goes.
 */
object EmbedHtml {
    /** A JavaScript string literal that can't end the string or the script, wherever it's placed. */
    fun jsString(value: String): String =
        buildString {
            append('"')
            for (char in value) {
                when {
                    char == '"' -> append("\\\"")
                    char == '\\' -> append("\\\\")
                    char == '<' -> append("\\u003c")
                    char == '>' -> append("\\u003e")
                    char == '&' -> append("\\u0026")
                    char == '\'' -> append("\\u0027")
                    char.code < SPACE || char == ' ' || char == ' ' ->
                        append("\\u").append(char.code.toString(HEX).padStart(UNICODE_DIGITS, '0'))
                    else -> append(char)
                }
            }
            append('"')
        }

    /** Text for an HTML attribute value or element content. */
    fun attribute(value: String): String =
        value
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&#39;")

    /**
     * The Content-Security-Policy of MeTime's own page. It never reaches inside an embedded frame:
     * what the player or post loads there is left as its source intends (research R11).
     */
    fun csp(
        scripts: Set<String>,
        frames: Set<String>,
        /** Only for a source whose own script needs `eval` (Spotify's iFrame API). */
        allowEval: Boolean = false,
    ): String =
        listOf(
            "default-src 'none'",
            "script-src 'unsafe-inline'${if (allowEval) " 'unsafe-eval'" else ""} ${scripts.joinToString(" ")}",
            "frame-src ${frames.joinToString(" ")}",
            "style-src 'unsafe-inline'",
            "img-src https: data:",
            "connect-src https:",
        ).joinToString("; ")

    /** The page's `send(message)`: MeTime's message channel on either platform (contracts/embed-bridge.md). */
    const val SEND_FUNCTION =
        "function send(message) {\n" +
            "    var text = JSON.stringify(message);\n" +
            "    if (window.webkit && window.webkit.messageHandlers && window.webkit.messageHandlers.metime) {\n" +
            "      window.webkit.messageHandlers.metime.postMessage(text);\n" +
            "    } else if (window.metime && window.metime.postMessage) {\n" +
            "      window.metime.postMessage(text);\n" +
            "    }\n" +
            "  }"

    private const val SPACE = 0x20
    private const val HEX = 16
    private const val UNICODE_DIGITS = 4
}
