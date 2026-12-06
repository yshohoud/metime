package app.metime.core.shows

/**
 * The reader's page around sanitised content (research R10): no script can run (a CSP of
 * `default-src 'none'`), pictures only over https, no referrer, the system font at the reader's
 * Dynamic Type size, and the theme's light and dark colours. The body is already sanitised by
 * [FeedContentSanitizer] and is used as given; only the title is escaped here.
 */
object ReaderTemplate {
    const val CSP = "default-src 'none'; img-src https:; style-src 'unsafe-inline'; base-uri 'none'; form-action 'none'"

    fun document(
        title: String,
        body: String,
    ): String {
        val heading = escape(title)
        return buildString {
            append("<!DOCTYPE html>\n<html><head><meta charset=\"utf-8\">")
            append("<meta http-equiv=\"Content-Security-Policy\" content=\"$CSP\">")
            append("<meta name=\"referrer\" content=\"no-referrer\">")
            append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
            append("<title>").append(heading).append("</title>")
            append("<style>").append(STYLE).append("</style></head>")
            append("<body><article><h1>").append(heading).append("</h1>")
            append(body)
            append("</article></body></html>")
        }
    }

    private fun escape(text: String): String =
        buildString(text.length) {
            for (c in text) {
                when (c) {
                    '&' -> append("&amp;")
                    '<' -> append("&lt;")
                    '>' -> append("&gt;")
                    '"' -> append("&quot;")
                    else -> append(c)
                }
            }
        }

    // Hand-picked to sit with the app's theme (design/tokens.json has only the brand seed).
    // `-apple-system-body` is WebKit's Dynamic Type; Android (US6) sets its own text zoom.
    private val STYLE =
        """
        :root { color-scheme: light dark; --text: #1C1B1F; --secondary: #5F5C66; --background: #FFFFFF;
          --link: #5B4BDB; --rule: rgba(0,0,0,0.12); }
        @media (prefers-color-scheme: dark) { :root { --text: #EDEAF2; --secondary: #B4B0BC;
          --background: #121114; --link: #B3A8FF; --rule: rgba(255,255,255,0.16); } }
        html { font: -apple-system-body; font-family: system-ui, -apple-system, sans-serif;
          -webkit-text-size-adjust: 100%; }
        body { margin: 0; padding: 16px 20px 48px; color: var(--text); background: var(--background);
          line-height: 1.5; overflow-wrap: anywhere; }
        article { max-width: 42em; margin: 0 auto; }
        h1 { font-size: 1.6em; line-height: 1.25; margin: 0 0 0.75em; }
        a { color: var(--link); }
        img { max-width: 100%; height: auto; }
        pre { overflow-x: auto; }
        blockquote { margin-left: 0; padding-left: 1em; border-left: 3px solid var(--rule); color: var(--secondary); }
        table { border-collapse: collapse; display: block; overflow-x: auto; }
        th, td { border: 1px solid var(--rule); padding: 4px 8px; }
        hr { border: 0; border-top: 1px solid var(--rule); }
        """.trimIndent()
}
