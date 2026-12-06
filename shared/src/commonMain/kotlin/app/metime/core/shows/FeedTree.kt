package app.metime.core.shows

import app.metime.core.logging.coreLog
import nl.adaptivity.xmlutil.EventType
import nl.adaptivity.xmlutil.XmlException
import nl.adaptivity.xmlutil.core.KtXmlReader

/** Elements nested deeper than this are skipped with their content (Constitution X). */
private const val MAX_DEPTH = 64

/** Elements in one document: five thousand items of a few dozen fields each, with room to spare. */
private const val MAX_ELEMENTS = 500_000

/** Attributes on one element: real feeds use a handful. */
private const val MAX_ATTRIBUTES = 64

/** The most text one element keeps. */
private const val TEXT_CAP = 1_024 * 1_024

/** Namespaces feeds use (compared in lower case; some feeds capitalise the iTunes one). */
internal object NS {
    const val ATOM = "http://www.w3.org/2005/atom"
    const val ITUNES = "http://www.itunes.com/dtds/podcast-1.0.dtd"
    const val CONTENT = "http://purl.org/rss/1.0/modules/content/"
    const val MEDIA = "http://search.yahoo.com/mrss/"
    const val DC = "http://purl.org/dc/elements/1.1/"
    const val RSS1 = "http://purl.org/rss/1.0/"
    const val RDF = "http://www.w3.org/1999/02/22-rdf-syntax-ns#"
    const val GOOGLEPLAY = "http://www.google.com/schemas/play-podcasts/1.0"
}

/** An element of the document, kept only while its parent needs it. */
internal class Node(
    val ns: String,
    val local: String,
    val attributes: Map<String, String>,
    val depth: Int,
) {
    /** Text and child elements in document order. */
    val parts = ArrayList<Any>(2)
    private var textLength = 0

    fun addText(text: String) {
        if (textLength >= TEXT_CAP) return
        val kept = text.take(TEXT_CAP - textLength)
        textLength += kept.length
        if (parts.lastOrNull() is StringBuilder) {
            (parts.last() as StringBuilder).append(
                kept,
            )
        } else {
            parts.add(StringBuilder(kept))
        }
    }

    val children: List<Node> get() = parts.filterIsInstance<Node>()

    /** The element's own text (CDATA included), trimmed. */
    fun text(): String = parts.filterIsInstance<StringBuilder>().joinToString("").trim()

    /** Text and child markup in order: the HTML of an Atom `type="xhtml"` element. */
    fun markup(): String = buildString { parts.forEach { appendPart(this, it) } }.trim()

    private fun appendPart(
        out: StringBuilder,
        part: Any,
    ) {
        when (part) {
            is StringBuilder -> part.forEach { escapeText(out, it) }
            is Node -> {
                out.append('<').append(part.local)
                part.attributes.forEach { (name, value) ->
                    if (':' !in
                        name
                    ) {
                        out
                            .append(' ')
                            .append(name)
                            .append("=\"")
                            .append(escapeAttribute(value))
                            .append('"')
                    }
                }
                out.append('>')
                part.parts.forEach { appendPart(out, it) }
                out.append("</").append(part.local).append('>')
            }
        }
    }

    fun child(
        ns: String,
        local: String,
    ): Node? = parts.firstOrNull { it is Node && it.ns == ns && it.local == local } as Node?

    fun all(
        ns: String,
        local: String,
    ): List<Node> = parts.filter { it is Node && it.ns == ns && it.local == local }.map { it as Node }

    fun attribute(name: String): String? = attributes[name]?.trim()?.takeIf { it.isNotEmpty() }
}

private fun escapeText(
    out: StringBuilder,
    c: Char,
) {
    when (c) {
        '<' -> out.append("&lt;")
        '>' -> out.append("&gt;")
        '&' -> out.append("&amp;")
        else -> out.append(c)
    }
}

private fun escapeAttribute(value: String): String =
    buildString { value.forEach { if (it == '"') append("&quot;") else escapeText(this, it) } }

/**
 * Builds the document's tree, handing each finished item to [Tree.items] instead of keeping it
 * in its channel, so memory stays proportional to one item. Malformed XML after at least one
 * complete item keeps what was read (contracts/feed-format.md "Parsing").
 */
internal class FeedTree private constructor() {
    val items = ArrayList<Node>()
    var root: Node? = null

    companion object {
        // A single-pass scanner: one branch per construct, each character looked at once.
        @Suppress(
            "CyclomaticComplexMethod",
            "LongMethod",
            "NestedBlockDepth",
            "LoopWithTooManyJumpStatements",
            "ReturnCount",
        )
        fun build(text: String): Node? {
            val tree = FeedTree()
            val stack = ArrayList<Node>()
            var skipDepth = -1
            var partial = false
            var elements = 0
            val reader = KtXmlReader(text, false, true)
            try {
                while (reader.hasNext()) {
                    when (reader.next()) {
                        EventType.START_ELEMENT -> {
                            // A budget for the whole document: millions of empty elements or
                            // attributes would run out of memory (T076 review). What was read stays.
                            elements++
                            if (elements > MAX_ELEMENTS || reader.attributeCount > MAX_ATTRIBUTES) {
                                coreLog.w { "Feed XML has too many elements or attributes; read stops" }
                                if (!keepPartial(tree, null)) return null
                                partial = true
                                break
                            }
                            if (skipDepth >= 0 || stack.size >= MAX_DEPTH) {
                                if (skipDepth < 0) skipDepth = stack.size
                                stack.add(Node("", "", emptyMap(), stack.size))
                                continue
                            }
                            val attributes = LinkedHashMap<String, String>()
                            for (i in 0 until reader.attributeCount) {
                                val ns = reader.getAttributeNamespace(i)
                                val name = reader.getAttributeLocalName(i)
                                attributes[if (ns.isEmpty()) name else "${ns.lowercase()}|$name"] =
                                    reader.getAttributeValue(i)
                            }
                            val node =
                                Node(
                                    namespace(reader.namespaceURI, reader.prefix),
                                    reader.localName,
                                    attributes,
                                    stack.size,
                                )
                            if (stack.isEmpty()) tree.root = node else stack.last().parts.add(node)
                            stack.add(node)
                        }
                        EventType.END_ELEMENT -> {
                            val node = stack.removeAt(stack.lastIndex)
                            if (skipDepth >= 0) {
                                if (stack.size <= skipDepth) skipDepth = -1
                                continue
                            }
                            if (isItem(node) && stack.isNotEmpty()) {
                                stack.last().parts.remove(node)
                                if (tree.items.size < FeedParser.MAX_ITEMS) tree.items.add(node)
                            }
                        }
                        EventType.TEXT, EventType.CDSECT, EventType.ENTITY_REF, EventType.IGNORABLE_WHITESPACE ->
                            if (skipDepth < 0) stack.lastOrNull()?.addText(reader.text)
                        // FeedText.prepare removes every DOCTYPE; one that reaches the reader got past it
                        // (stage 1 review). Its entities are recorded but none expanded yet: stop here.
                        EventType.DOCDECL -> {
                            coreLog.w { "Feed XML kept a DOCTYPE; not read" }
                            return null
                        }
                        else -> Unit
                    }
                }
            } catch (e: XmlException) {
                // Broken: what was read before is kept when it holds an item.
                if (!keepPartial(tree, e)) return null
                partial = true
            } catch (e: IllegalStateException) {
                // xmlutil reports a document that ends mid-element ("Unexpected EOF") this way.
                if (!keepPartial(tree, e)) return null
                partial = true
            } catch (e: IllegalArgumentException) {
                // xmlutil's "Unknown entity": prepare leaves none, but a hostile document isn't trusted.
                if (!keepPartial(tree, e)) return null
                partial = true
            }
            val root = tree.root ?: return null
            root.parts.add(ItemList(tree.items, partial))
            return root
        }

        private fun keepPartial(
            tree: FeedTree,
            e: Exception?,
        ): Boolean {
            coreLog.i {
                "Feed XML ended early (${e?.let { it::class.simpleName } ?: "budget"}); ${tree.items.size} items read"
            }
            return tree.items.isNotEmpty()
        }

        private fun isItem(node: Node): Boolean =
            (node.local == "item" && (node.ns == "" || node.ns == NS.RSS1)) ||
                (node.local == "entry" && (node.ns == NS.ATOM || node.ns == ""))

        /** The namespace in lower case; known prefixes stand in for a missing or misspelled one. */
        private fun namespace(
            uri: String,
            prefix: String,
        ): String {
            val lower = uri.lowercase()
            return when {
                lower.isNotEmpty() && lower in KNOWN -> lower
                prefix == "itunes" -> NS.ITUNES
                prefix == "media" -> NS.MEDIA
                prefix == "content" -> NS.CONTENT
                prefix == "dc" -> NS.DC
                prefix == "atom" -> NS.ATOM
                else -> lower
            }
        }

        private val KNOWN = setOf(NS.ATOM, NS.ITUNES, NS.CONTENT, NS.MEDIA, NS.DC, NS.RSS1, NS.RDF)
    }
}

/** The items of a document, in order, attached to its root once read. */
internal class ItemList(
    val items: List<Node>,
    /** The document broke after these items. */
    val partial: Boolean = false,
)

internal fun Node.items(): List<Node> = (parts.lastOrNull() as? ItemList)?.items.orEmpty()

/** Whether the document broke after the items read. */
internal fun Node.isPartial(): Boolean = (parts.lastOrNull() as? ItemList)?.partial == true
