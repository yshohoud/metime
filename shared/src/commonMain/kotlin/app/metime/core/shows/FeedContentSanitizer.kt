package app.metime.core.shows

import app.metime.core.lookup.HtmlScanner

/**
 * Reduces feed HTML to an allow-list (research R10, Constitution X): what's left can't run script,
 * load anything but https pictures, or take the reader anywhere but http(s) and mailto links. One
 * linear pass with a bounded stack, so adversarial nesting costs no more than its length.
 */
internal object FeedContentSanitizer {
    /** The most a post's or show's content may be after sanitising (data-model.md feed_episode.content). */
    const val CONTENT_MAX = 512 * 1_024
    const val DESCRIPTION_MAX = 64 * 1_024

    /** An episode row's plain-text summary (data-model.md feed_episode.summary). */
    const val SUMMARY_MAX = 300

    private const val DEPTH_MAX = 64
    private const val TAG_MAX = 16 * 1_024
    private const val TEXT_ATTRIBUTE_MAX = 500
    private const val SIZE_DIGITS_MAX = 4
    private const val COMMENT_START = "<!--"
    private const val COMMENT_END = "-->"

    private fun isNameChar(c: Char) = c.isLetterOrDigit() || c == '-' || c == ':'

    private val allowed =
        setOf(
            "p",
            "br",
            "hr",
            "h1",
            "h2",
            "h3",
            "h4",
            "h5",
            "h6",
            "strong",
            "b",
            "em",
            "i",
            "u",
            "s",
            "blockquote",
            "pre",
            "code",
            "ul",
            "ol",
            "li",
            "a",
            "figure",
            "figcaption",
            "img",
            "table",
            "thead",
            "tbody",
            "tr",
            "th",
            "td",
            "sup",
            "sub",
        )
    private val void = setOf("br", "hr", "img")

    /** Removed with everything inside them. */
    private val dropped =
        setOf(
            "script",
            "style",
            "object",
            "embed",
            "form",
            "svg",
            "math",
            "template",
            "noscript",
            "head",
            "title",
            "select",
            "textarea",
            "button",
            "canvas",
            "applet",
            "frameset",
            "noembed",
            "xmp",
        )

    /** Replaced by a link to their address (research R10). */
    private val media = setOf("iframe", "video", "audio")

    /** Text inside these is broken onto its own line in plain text. */
    private val blocks =
        setOf(
            "p",
            "br",
            "hr",
            "h1",
            "h2",
            "h3",
            "h4",
            "h5",
            "h6",
            "blockquote",
            "pre",
            "ul",
            "ol",
            "li",
            "figure",
            "figcaption",
            "table",
            "tr",
            "div",
            "section",
            "article",
            "header",
            "footer",
        )

    /** Sanitised HTML of [html], at most [max] characters; relative addresses resolved against [base]. */
    fun sanitize(
        html: String,
        base: String?,
        max: Int = CONTENT_MAX,
    ): String = Sanitizer(html, base, max).run()

    /**
     * Plain text of [html]: tags removed, references decoded, whitespace collapsed.
     * Single pass: its branches are the grammar.
     */
    @Suppress("LoopWithTooManyJumpStatements")
    fun plainText(html: String): String {
        val out = StringBuilder(minOf(html.length, CONTENT_MAX))
        // A tag whose closer wasn't found from some place has none further on either: it's never
        // searched for again, so unclosed tags stay linear (T076 review).
        val neverClosed = HashSet<String>()
        var i = 0
        val n = html.length
        while (i < n) {
            val c = html[i]
            if (c != '<') {
                out.append(c)
                i++
                continue
            }
            val tag = Tag.read(html, i)
            if (tag == null) {
                out.append(c)
                i++
                continue
            }
            if (tag.name in dropped && !tag.closing && !selfClosed(tag)) {
                // Text that names a tag ("Why <script> blocks rendering") keeps its words when nothing
                // closes it: only the tag goes (stage 1 review).
                val close = if (tag.name in neverClosed) null else closeOrNull(html, tag.end, tag.name)
                if (close == null) neverClosed += tag.name
                i = close ?: tag.end
                continue
            }
            if (tag.name in blocks) out.append(' ')
            i = tag.end
        }
        return collapse(HtmlEntities.decode(out.toString()))
    }

    /** The first [SUMMARY_MAX] characters of [html]'s text, cut at a word, or null when it has none. */
    fun summary(html: String?): String? {
        val text = html?.let(::plainText)?.takeIf { it.isNotEmpty() } ?: return null
        if (text.length <= SUMMARY_MAX) return text
        val cut = text.take(SUMMARY_MAX - 1)
        val space = cut.lastIndexOf(' ')
        return (if (space > SUMMARY_MAX / 2) cut.take(space) else cut).trimEnd() + "…"
    }

    private fun collapse(text: String): String {
        val out = StringBuilder(text.length)
        var space = false
        for (c in text) {
            if (c.isWhitespace() || c == '\u00A0') {
                space = true
            } else if (c >= ' ' || c == '\t') {
                if (space && out.isNotEmpty()) out.append(' ')
                space = false
                out.append(c)
            }
        }
        return out.toString()
    }

    /** The index after `</name>` from [from], or the end of [html] when it never closes. */
    private fun closeOf(
        html: String,
        from: Int,
        name: String,
    ): Int = closeOrNull(html, from, name) ?: html.length

    /**
     * Whether [tag] ends itself. HTML ignores the slash in `<script/>` and `<style/>`: their content
     * still follows and is dropped with them (stage 1 review). SVG and MathML honour it.
     */
    private fun selfClosed(tag: Tag): Boolean = tag.selfClosing && tag.name !in rawText

    private val rawText = setOf("script", "style", "template", "object", "form")

    /** The index after `</name>` from [from], or null when it never closes. */
    private fun closeOrNull(
        html: String,
        from: Int,
        name: String,
    ): Int? {
        var i = from
        while (true) {
            val at = html.indexOf("</", i)
            if (at < 0) return null
            if (html.regionMatches(at + 2, name, 0, name.length, ignoreCase = true)) {
                val end = html.indexOf('>', at)
                return if (end < 0) html.length else end + 1
            }
            i = at + 2
        }
    }

    /** One tag: its lower-case name, its attributes' text, whether it closes or closes itself. */
    private class Tag(
        val name: String,
        val inside: String,
        val closing: Boolean,
        val end: Int,
    ) {
        /** `<iframe … />`: nothing inside to skip. */
        val selfClosing: Boolean get() = inside.trimEnd().endsWith("/")

        companion object {
            /**
             * The tag at [start] (a `<`), or null when it isn't one (then `<` is text).
             * Single pass: its branches are the grammar.
             */
            @Suppress("CyclomaticComplexMethod", "ReturnCount")
            fun read(
                html: String,
                start: Int,
            ): Tag? {
                var i = start + 1
                if (i >= html.length) return null
                if (html.startsWith("!--", i)) {
                    val end = html.indexOf(COMMENT_END, i + COMMENT_START.length - 1)
                    return Tag("!--", "", closing = true, end = if (end < 0) html.length else end + COMMENT_END.length)
                }
                if (html[i] == '!' || html[i] == '?') {
                    val end = html.indexOf('>', i)
                    return Tag("!", "", closing = true, end = if (end < 0) html.length else end + 1)
                }
                val closing = html[i] == '/'
                if (closing) i++
                if (i >= html.length || !html[i].isLetter()) return null
                val nameStart = i
                while (i < html.length && isNameChar(html[i])) i++
                val name = html.substring(nameStart, i).lowercase()
                // A tag still open after TAG_MAX characters is junk: it's dropped whole, so each
                // character is looked at once (no rescanning from the next `<`).
                val end = tagEnd(html, i) ?: return Tag("!", "", closing = true, end = i + TAG_MAX)
                return Tag(name, html.substring(i, end - 1), closing, end)
            }

            /** The index after the `>` that ends a tag, honouring quotes; null past [TAG_MAX]. */
            private fun tagEnd(
                html: String,
                from: Int,
            ): Int? {
                var quote: Char? = null
                val limit = minOf(html.length, from + TAG_MAX)
                for (i in from until limit) {
                    val c = html[i]
                    when {
                        quote != null -> if (c == quote) quote = null
                        c == '"' || c == '\'' -> quote = c
                        c == '>' -> return i + 1
                    }
                }
                return if (limit == html.length) html.length else null
            }
        }
    }

    private class Sanitizer(
        private val html: String,
        private val base: String?,
        private val max: Int,
    ) {
        private val out = StringBuilder(minOf(html.length, max))
        private val open = ArrayList<String>()

        // A single-pass scanner: one branch per construct, each character looked at once.
        @Suppress("CyclomaticComplexMethod", "LoopWithTooManyJumpStatements")
        fun run(): String {
            var i = 0
            val n = html.length
            while (i < n && out.length < max) {
                val lt = html.indexOf('<', i).let { if (it < 0) n else it }
                if (lt > i) text(html.substring(i, lt))
                if (lt >= n) break
                val tag = Tag.read(html, lt)
                if (tag == null) {
                    text("<")
                    i = lt + 1
                    continue
                }
                i =
                    when {
                        tag.name == "!--" || tag.name == "!" -> tag.end
                        tag.closing -> {
                            close(tag.name)
                            tag.end
                        }
                        tag.name in dropped -> if (selfClosed(tag)) tag.end else closeOf(html, tag.end, tag.name)
                        tag.name in media -> {
                            val after = if (tag.selfClosing) tag.end else closeOf(html, tag.end, tag.name)
                            mediaLink(tag, html.substring(tag.end, maxOf(tag.end, after)))
                            after
                        }
                        tag.name in allowed -> {
                            start(tag)
                            tag.end
                        }
                        else -> tag.end // Unknown tags go; their text stays.
                    }
            }
            for (name in open.asReversed()) out.append("</").append(name).append('>')
            return out.toString().trim()
        }

        private fun text(raw: String) {
            val decoded = HtmlEntities.decode(raw)
            for (c in decoded) {
                if (out.length >= max) return
                when (c) {
                    '<' -> out.append("&lt;")
                    '>' -> out.append("&gt;")
                    '&' -> out.append("&amp;")
                    '\u0000' -> Unit
                    else -> out.append(c)
                }
            }
        }

        // A single-pass scanner: one branch per construct, each character looked at once.
        @Suppress("CyclomaticComplexMethod")
        private fun start(tag: Tag) {
            val attributes = HtmlScanner.attributes(tag.inside)
            val kept = StringBuilder()
            when (tag.name) {
                "a" -> {
                    link(attributes["href"])?.let { kept.attribute("href", it) }
                    attributes["title"]?.let { kept.attribute("title", it.take(TEXT_ATTRIBUTE_MAX)) }
                }
                "img" -> {
                    val src = picture(attributes["src"]) ?: return // A picture MeTime may not load is dropped.
                    kept.attribute("src", src)
                    for (name in listOf("alt", "title")) {
                        attributes[name]?.let { kept.attribute(name, it.take(TEXT_ATTRIBUTE_MAX)) }
                    }
                    for (name in listOf("width", "height")) {
                        attributes[name]
                            ?.takeIf { it.length <= SIZE_DIGITS_MAX && it.isNotEmpty() && it.all(Char::isDigit) }
                            ?.let { kept.attribute(name, it) }
                    }
                }
                else -> Unit
            }
            if (tag.name !in void && open.size >= DEPTH_MAX) return
            out
                .append('<')
                .append(tag.name)
                .append(kept)
                .append('>')
            if (tag.name !in void) open.add(tag.name)
        }

        private fun close(name: String) {
            val at = open.lastIndexOf(name)
            if (at < 0) return
            while (open.size > at) out.append("</").append(open.removeAt(open.lastIndex)).append('>')
        }

        private fun mediaLink(
            tag: Tag,
            inner: String,
        ) {
            val src =
                HtmlScanner.attributes(tag.inside)["src"]
                    ?: HtmlScanner.tags(inner, "source").firstNotNullOfOrNull { it["src"] }
            val address = link(src)?.takeIf { it.startsWith("http") } ?: return
            out.append("<p><a href=\"").append(escape(address)).append("\">")
            text(address)
            out.append("</a></p>")
        }

        private fun StringBuilder.attribute(
            name: String,
            value: String,
        ) {
            append(' ')
                .append(name)
                .append("=\"")
                .append(escape(value))
                .append('"')
        }

        private fun link(raw: String?): String? {
            val value = clean(raw) ?: return null
            if (value.startsWith("mailto:", ignoreCase = true)) return value
            return FeedUrls.resolve(value, base)?.takeIf { FeedUrls.isWeb(it) }
        }

        private fun picture(raw: String?): String? {
            val value = clean(raw) ?: return null
            return FeedUrls.resolve(value, base)?.let(FeedUrls::https)
        }

        /** An attribute's address: references decoded, whitespace and control characters removed. */
        private fun clean(raw: String?): String? =
            raw
                ?.let(HtmlEntities::decode)
                ?.filterNot { it.isWhitespace() || it < ' ' }
                ?.takeIf { it.isNotEmpty() && it.length <= FeedUrls.URL_MAX }

        private fun escape(value: String): String =
            buildString(value.length) {
                for (c in value) {
                    when (c) {
                        '&' -> append("&amp;")
                        '"' -> append("&quot;")
                        '<' -> append("&lt;")
                        '>' -> append("&gt;")
                        else -> if (c >= ' ') append(c)
                    }
                }
            }
    }
}
