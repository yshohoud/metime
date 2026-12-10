package app.metime.core.lookup

import app.metime.core.capture.ShareParser
import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.Validation
import app.metime.core.shows.FeedDiscovery
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/**
 * The general page parser, for any page a source's own details service doesn't cover. Open Graph
 * tags first (`og:title`, `og:image`); without them, the `<title>` element, then the page's own
 * heading and text. Title, in order: `og:title`, `twitter:title`, `<title>`, the first `<h1>`, and
 * last the first line of the description (`og:description`, else `description`). A site's own name
 * is taken off the end of a title ("Slow mornings | Example Blog"), and a title that is only the
 * site's name is skipped. Site readers ([TikTokPage], [FacebookPage]) adjust what this finds.
 */
internal object GeneralPage {
    /** The longest title taken from a description's first line; longer lines are cut between words. */
    const val LOOKUP_FIRST_LINE_MAX = 120

    private const val ARTICLE_MIN_WORDS = 150L
    private val articleTypes =
        setOf("article", "newsarticle", "blogposting", "report", "scholarlyarticle", "techarticle")

    fun details(
        html: String,
        pageUrl: String,
        siteHint: String? = null,
    ): ItemDetails {
        val metas = Html.metas(html)
        val ld = Html.jsonLd(html).mapNotNull(JsonLd::parse).flatMap(JsonLd::objects)
        val ldTypes = ld.flatMap(JsonLd::types)
        val ldWords = ld.firstNotNullOfOrNull { (it["wordCount"] as? JsonPrimitive)?.longOrNull }
        val ldDuration = ld.firstNotNullOfOrNull { (it["duration"] as? JsonPrimitive)?.contentOrNull }
        val words = ldWords ?: Html.wordCount(html).takeIf { it > 0 }
        val isArticle =
            Html.meta(metas, "og:type")?.equals("article", ignoreCase = true) == true ||
                ldTypes.any { it.lowercase() in articleTypes } ||
                (words ?: 0) >= ARTICLE_MIN_WORDS
        return ItemDetails(
            title = title(html, metas, siteHint),
            pictureUrl = Html.meta(metas, "og:image", "og:image:url", "twitter:image", "twitter:image:src"),
            durationSeconds = ldDuration?.let(JsonLd::isoSeconds),
            wordCount = words,
            kind = ItemKind.Article.takeIf { isArticle },
            author = Html.meta(metas, "author", "article:author"),
            siteName = Html.meta(metas, "og:site_name"),
            followableFeed = FeedDiscovery.feeds(html, pageUrl).firstOrNull()?.url,
        )
    }

    private val separators = listOf(" | ", " - ", " – ", " — ", " · ")
    private val spaces = Regex("\\s+")

    private fun title(
        html: String,
        metas: List<Map<String, String>>,
        /** The site's name when the page doesn't give `og:site_name` (a known source, "Facebook"). */
        siteHint: String? = null,
    ): String? {
        val site = (Html.meta(metas, "og:site_name")?.let(::text) ?: siteHint)?.takeIf { it.isNotEmpty() }
        val candidates =
            sequenceOf(
                { Html.meta(metas, "og:title") },
                { Html.meta(metas, "twitter:title") },
                { Html.title(html) },
                { Html.heading(html) },
            )
        val title =
            candidates
                .mapNotNull { it()?.let(::text) }
                .map { withoutSite(it, site) }
                // A site reader skips a title that is only its site's name ("Facebook"); a general
                // page keeps it (a home page's og:title is its name).
                .firstOrNull { it.isNotEmpty() && (siteHint == null || !it.equals(site, ignoreCase = true)) }
                ?: Html.meta(metas, "og:description", "description")?.let(::firstLine)
        // Decoded here to compare and cut; escaped again because DetailsParser.clean decodes once.
        return title?.let(::escape)
    }

    private fun withoutSite(
        title: String,
        site: String?,
    ): String {
        if (site == null) return title
        val suffix = separators.map { it + site }.firstOrNull { title.endsWith(it, ignoreCase = true) }
        return if (suffix == null) title else title.dropLast(suffix.length).trim()
    }

    /** Tags removed, entities decoded, spaces collapsed to one line. */
    private fun text(value: String): String = Html.text(value).replace(spaces, " ").trim()

    private fun escape(value: String): String = value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    /** The first non-blank line of [value], cut between words to [LOOKUP_FIRST_LINE_MAX] characters. */
    private fun firstLine(value: String): String? {
        val line =
            Html
                .decodeEntities(value)
                .lineSequence()
                .map { it.replace(spaces, " ").trim() }
                .firstOrNull { it.isNotEmpty() }
                ?: return null
        if (Validation.codePoints(line) <= LOOKUP_FIRST_LINE_MAX) return line
        val head = ShareParser.limit(line, LOOKUP_FIRST_LINE_MAX + 1)
        val atWord = head.substringBeforeLast(' ', missingDelimiterValue = "").trimEnd()
        return atWord.ifEmpty { ShareParser.limit(line, LOOKUP_FIRST_LINE_MAX) } + "…"
    }
}
