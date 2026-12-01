package app.metime.core.lookup

/**
 * The low-level, linear scanning behind [Html]: finding tags and elements by plain index searches,
 * reading attributes, removing script blocks and tags. Never a backtracking pattern, because pages
 * are untrusted and up to 2 MB (feature 003 review H3).
 */
internal object HtmlScanner {
    /** Tags longer than this are skipped rather than read (Instagram's picture tags reach ~11 KB). */
    const val TAG_LIMIT = 64 * 1_024

    private val blockElements = listOf("script", "style", "noscript", "template")

    /** One element: its start tag's text, its body, and the index just after its end tag. */
    class Element(
        val openTag: String,
        val body: String,
        val after: Int,
    )

    /** Attributes of every `<name ...>` tag in [html], in order. */
    fun tags(
        html: String,
        name: String,
    ): Sequence<Map<String, String>> =
        sequence {
            var start = findTag(html, name, 0)
            var end = if (start < 0) -1 else html.indexOf('>', start)
            while (start >= 0 && end >= 0) {
                if (end - start <= TAG_LIMIT) yield(attributes(html.substring(start + name.length + 1, end)))
                start = findTag(html, name, end + 1)
                end = if (start < 0) -1 else html.indexOf('>', start)
            }
        }

    /** Parses `name="value" name='value' name=value` pairs from the inside of one tag, linearly. */
    fun attributes(inside: String): Map<String, String> {
        val reader = AttributeReader(inside)
        val out = mutableMapOf<String, String>()
        var attribute = reader.next()
        while (attribute != null) {
            out.getOrPut(attribute.first) { attribute.second }
            attribute = reader.next()
        }
        return out
    }

    /** Reads one attribute at a time from the inside of a tag. */
    private class AttributeReader(
        private val text: String,
    ) {
        private var i = 0

        fun next(): Pair<String, String>? {
            skip { !isNameChar(it) }
            val nameStart = i
            skip(::isNameChar)
            if (i == nameStart) return null
            val name = text.substring(nameStart, i).lowercase()
            skip(Char::isWhitespace)
            if (i >= text.length || text[i] != '=') return name to ""
            i++
            skip(Char::isWhitespace)
            return name to value()
        }

        private fun value(): String {
            val quote = text.getOrNull(i)?.takeIf { it == '"' || it == '\'' }
            if (quote == null) {
                val start = i
                skip { !it.isWhitespace() }
                return text.substring(start, i)
            }
            val start = i + 1
            val end = text.indexOf(quote, start).let { if (it < 0) text.length else it }
            i = end + 1
            return text.substring(start, end)
        }

        private inline fun skip(predicate: (Char) -> Boolean) {
            while (i < text.length && predicate(text[i])) i++
        }
    }

    private fun isNameChar(c: Char) = c.isLetterOrDigit() || c in "-_:."

    /** The first `<name ...>body</name>` at or after [from], or null when there's none or no end tag. */
    fun element(
        html: String,
        name: String,
        from: Int,
    ): Element? {
        val start = findTag(html, name, from).takeIf { it >= 0 } ?: return null
        val openEnd = html.indexOf('>', start).takeIf { it >= 0 } ?: return null
        val close = html.indexOf("</$name", openEnd + 1, ignoreCase = true).takeIf { it >= 0 } ?: return null
        val after = html.indexOf('>', close).let { if (it < 0) html.length else it + 1 }
        return Element(
            html.substring(start, minOf(openEnd, start + TAG_LIMIT)),
            html.substring(openEnd + 1, close),
            after,
        )
    }

    /** Index of the next `<name` start tag at or after [from], or -1. */
    fun findTag(
        html: String,
        name: String,
        from: Int,
    ): Int {
        var found = html.indexOf("<$name", from, ignoreCase = true)
        while (found >= 0 && !tagAt(html, found, name)) found = html.indexOf("<$name", found + 1, ignoreCase = true)
        return found
    }

    /** True when a `<name` start tag (followed by a space, `>` or `/`) begins exactly at [index]. */
    private fun tagAt(
        html: String,
        index: Int,
        name: String,
    ): Boolean {
        if (!html.regionMatches(index + 1, name, 0, name.length, ignoreCase = true)) return false
        val next = html.getOrNull(index + name.length + 1) ?: return true
        return next.isWhitespace() || next == '>' || next == '/'
    }

    /** Removes `<script>`, `<style>`, `<noscript>` and `<template>` elements with their content. */
    fun stripBlocks(html: String): String {
        val out = StringBuilder(html.length)
        var i = 0
        while (i < html.length) {
            val next = html.indexOf('<', i).let { if (it < 0) html.length else it }
            out.append(html, i, next)
            i = if (next < html.length) skipElementAt(html, next, out) else next
        }
        return out.toString()
    }

    /** At a `<`: skips a whole block element (appending a space), or copies the `<` alone. */
    private fun skipElementAt(
        html: String,
        at: Int,
        out: StringBuilder,
    ): Int {
        val name = blockElements.firstOrNull { tagAt(html, at, it) }
        if (name == null) {
            out.append('<')
            return at + 1
        }
        out.append(' ')
        val close = html.indexOf("</$name", at, ignoreCase = true)
        return if (close < 0) html.length else html.indexOf('>', close).let { if (it < 0) html.length else it + 1 }
    }

    fun stripTags(html: String): String {
        val out = StringBuilder(html.length)
        var inTag = false
        for (c in html) {
            when {
                c == '<' -> inTag = true
                c == '>' && inTag -> {
                    inTag = false
                    out.append(' ')
                }
                !inTag -> out.append(c)
            }
        }
        return out.toString()
    }
}
