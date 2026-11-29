package app.metime.core.diagnostics

/**
 * Removes library contents, titles, URLs, file names, paths, notes, email addresses and account
 * IDs from a diagnostics event before it leaves the device (FR-025, Constitution X). Device model,
 * OS version, app version, exception types and code locations are kept.
 *
 * Free text is scrubbed by pattern (titles and notes reach messages only inside quotes, which are
 * removed); keyed values whose key names user data are removed whole. Server-side scrubbing in
 * Sentry is a second layer, not a substitute.
 */
object DiagnosticsScrubber {
    const val REMOVED = "[removed]"

    /** Keys whose values are user data, matched as substrings of the lower-cased key. */
    private val sensitiveKeys =
        listOf(
            "title",
            "url",
            "uri",
            "link",
            "note",
            "path",
            "file",
            "name",
            "account",
            "email",
            "user",
            "query",
            "text",
            "content",
        )

    private const val WORD = """[\p{L}\p{N}_.%+-]"""

    private val patterns =
        listOf(
            // URLs with a scheme, and bare www. addresses.
            Regex("""\b[a-zA-Z][a-zA-Z0-9+.-]*://\S+"""),
            Regex("""\bwww\.\S+"""),
            Regex("""$WORD+@[\p{L}\p{N}-]+(\.[\p{L}\p{N}-]+)+"""),
            // UUIDs, long hex IDs and prefixed IDs such as acct_93f2a7c1.
            Regex("""\b[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\b"""),
            Regex("""\b[A-Za-z]+[_-][0-9a-fA-F]{6,}\b"""),
            Regex("""\b[0-9a-fA-F]{12,}\b"""),
            // Absolute paths, spaces included (iOS paths contain "Application Support"); a path runs
            // to the end of the line or a quote or bracket (T148).
            Regex("""(?:/[^/\n"'()\[\]]+){2,}/?"""),
            Regex("""\b[A-Za-z]:\\[^\n"'()]+"""),
            // File names of the kinds a library holds, with up to four words before the extension.
            Regex(
                """(?:$WORD+ ){0,4}$WORD+\.(?:mp4|m4v|mov|mkv|webm|mp3|m4a|aac|wav|flac|ogg|pdf|epub|""" +
                    """txt|md|html?|json|csv|zip|db|sqlite|jpe?g|png|gif|heic|webp|docx?|xlsx?|pptx?)\b""",
                RegexOption.IGNORE_CASE,
            ),
        )

    /** Quoted text: titles, notes and other content. The opening quote must start a word. */
    private val quoted =
        listOf(
            Regex("""(^|[\s(\[:=,])'[^'\n]+'"""),
            Regex("""(^|[\s(\[:=,])"[^"\n]+""""),
            Regex("""(^|[\s(\[:=,])“[^”\n]+”"""),
            Regex("""(^|[\s(\[:=,])‘[^’\n]+’"""),
        )

    fun scrub(event: DiagnosticEvent): DiagnosticEvent =
        event.copy(
            message = event.message?.let(::scrubText),
            exceptions =
                event.exceptions.map { e ->
                    e.copy(
                        value = scrubText(e.value),
                        frames = e.frames.map { it.copy(absolutePath = null) },
                    )
                },
            breadcrumbs = event.breadcrumbs.map(::scrubText),
            tags = event.tags.scrubValues(),
            extras = event.extras.scrubValues(),
            userId = null,
            ipAddress = null,
        )

    fun scrubText(text: String): String {
        var result = text
        quoted.forEach { regex -> result = regex.replace(result) { "${it.groupValues[1]}$REMOVED" } }
        patterns.forEach { regex -> result = regex.replace(result, REMOVED) }
        return result
    }

    private fun Map<String, String>.scrubValues(): Map<String, String> =
        mapValues { (key, value) ->
            val lower = key.lowercase()
            if (sensitiveKeys.any { it in lower }) REMOVED else scrubText(value)
        }
}
