package app.metime.core.lookup

import app.metime.core.capture.LinkNormalizer
import app.metime.core.capture.ShareParser
import app.metime.core.capture.SourceRecognizer
import app.metime.core.feed.TestPictureAddresses
import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.Validation
import app.metime.core.shows.FeedDiscovery
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Turns a details response into [ItemDetails], validated (FR-018, research.md R6): plain-text
 * titles within the library's limit, https picture addresses only, sane lengths and word counts.
 * Returns null when there's nothing usable. Nothing here can change an item's saved link.
 */
object DetailsParser {
    private const val WORD_COUNT_MAX = 500_000L
    private const val DURATION_MAX_SECONDS = 48L * 60 * 60
    private const val ARTICLE_MIN_WORDS = 150L

    private val articleTypes =
        setOf("article", "newsarticle", "blogposting", "report", "scholarlyarticle", "techarticle")

    fun parse(
        step: LookupStep,
        source: String,
        body: FetchResponse.Body,
        testAddresses: TestPictureAddresses? = null,
    ): ItemDetails? {
        val text = Html.decode(body.bytes, body.contentType)
        val raw =
            when {
                step == LookupStep.SOURCE_DETAILS && source in setOf("youtube", "tiktok", "spotify") -> oEmbed(text)
                step == LookupStep.SOURCE_DETAILS && source == "x" -> xPost(text)
                step == LookupStep.SOURCE_DETAILS && source == "instagram" -> instagramEmbed(text)
                step == LookupStep.SOURCE_DETAILS -> metaEmbed(text)
                source == "tiktok" -> TikTokPage.details(text, page(text, body.finalUrl))
                else -> page(text, body.finalUrl)
            } ?: return null
        val resolved =
            if (step ==
                LookupStep.OWN_PAGE
            ) {
                SourceRecognizer.recognize(LinkNormalizer.normalize(body.finalUrl)).identityKey
            } else {
                null
            }
        // Where a short link really leads (a TikTok video) is worth keeping even with nothing else, so
        // duplicates merge; a plain address (`https://…`) isn't.
        val leadsToAnItem = resolved != null && !resolved.startsWith("https://")
        return clean(raw, body.finalUrl, testAddresses)
            .copy(resolvedIdentityKey = resolved)
            .takeIf { it.isUsable() || leadsToAnItem }
    }

    private fun ItemDetails.isUsable() =
        title != null ||
            pictureUrl != null ||
            wordCount != null ||
            durationSeconds != null ||
            author != null

    private fun oEmbed(text: String): ItemDetails? {
        val obj = parseObject(text) ?: return null
        return ItemDetails(
            title = obj.string("title"),
            pictureUrl = obj.string("thumbnail_url"),
            author = obj.string("author_name"),
            siteName = obj.string("provider_name"),
        )
    }

    private fun xPost(text: String): ItemDetails? {
        val obj = parseObject(text) ?: return null
        val media = (obj["mediaDetails"] as? JsonArray)?.firstOrNull() as? JsonObject
        val photo = (obj["photos"] as? JsonArray)?.firstOrNull() as? JsonObject
        val poster = (obj["video"] as? JsonObject)?.string("poster")
        return ItemDetails(
            title = obj.string("text"),
            pictureUrl = media?.string("media_url_https") ?: photo?.string("url") ?: poster,
            author = (obj["user"] as? JsonObject)?.string("name"),
            siteName = "X",
        )
    }

    private fun instagramEmbed(html: String): ItemDetails? {
        val image =
            HtmlScanner.tags(html, "img").firstOrNull { "EmbeddedMediaImage" in it["class"].orEmpty() }
                ?: return metaEmbed(html)
        val author =
            image["alt"]
                ?.let(Html::decodeEntities)
                ?.substringAfter("shared by ", "")
                ?.removePrefix("@")
                ?.takeIf { it.isNotBlank() }
        val caption =
            captionOf(html)
                ?.let(Html::text)
                ?.trim()
                ?.removePrefix(author.orEmpty())
        return ItemDetails(title = caption, pictureUrl = image["src"], author = author, siteName = "Instagram")
    }

    /** The Instagram embed's caption block, found by plain searches (linear). */
    private fun captionOf(html: String): String? {
        val start = html.indexOf("<div class=\"Caption\">").takeIf { it >= 0 } ?: return null
        val end = html.indexOf("<div class=\"CaptionComments\"", start).takeIf { it >= 0 } ?: return null
        return html.substring(start, end)
    }

    /**
     * Facebook and Threads embed pages: their Open Graph tags, else the first content picture
     * (not a site sprite or a profile photo). Their `<title>` is just the site's name. Facebook's
     * video page has no Open Graph tags: its caption and poster are links back to the video and the
     * poster's videos, marked `ref=embed_video` (undocumented, seen 2026-12-02).
     */
    private fun metaEmbed(html: String): ItemDetails? {
        val metas = Html.metas(html)
        val picture =
            Html.meta(metas, "og:image")
                ?: HtmlScanner
                    .tags(html, "img")
                    .mapNotNull { it["src"]?.let(Html::decodeEntities) }
                    .firstOrNull {
                        "scontent" in it && "s150x150" !in it && "rsrc.php" !in it && PROFILE_PHOTO !in it
                    }
        val videoLinks =
            embedLink
                .findAll(html)
                .map { Html.decodeEntities(it.groupValues[1]) to it.groupValues[2] }
                .filter { (attributes, _) -> "ref=embed_video" in attributes }
                .toList()
        val caption =
            videoLinks
                .firstOrNull { (attributes, _) -> Regex("""[?&]v=\d""").containsMatchIn(attributes) }
                ?.second
                ?.let(Html::decodeEntities)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
        val poster =
            videoLinks.firstNotNullOfOrNull { (attributes, _) ->
                titleAttribute
                    .find(attributes)
                    ?.groupValues
                    ?.get(1)
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
            }
        return ItemDetails(
            title = Html.meta(metas, "og:title", "og:description") ?: caption,
            pictureUrl = picture,
            author = poster,
        )
    }

    /** A link's attributes and its plain text (no markup inside). */
    private val embedLink = Regex("""<a\b([^>]*)>([^<]*)</a>""")
    private val titleAttribute = Regex("""\btitle="([^"]*)"""")

    /** Where Facebook keeps profile photos: never an item's picture. */
    private const val PROFILE_PHOTO = "/t39.30808-1/"

    private fun page(
        html: String,
        pageUrl: String,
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
            title = Html.meta(metas, "og:title", "twitter:title") ?: Html.title(html),
            pictureUrl = Html.meta(metas, "og:image", "og:image:url", "twitter:image", "twitter:image:src"),
            durationSeconds = ldDuration?.let(JsonLd::isoSeconds),
            wordCount = words,
            kind = ItemKind.Article.takeIf { isArticle },
            author = Html.meta(metas, "author", "article:author"),
            siteName = Html.meta(metas, "og:site_name"),
            followableFeed = FeedDiscovery.feeds(html, pageUrl).firstOrNull()?.url,
        )
    }

    /** Applies the validation rules to everything found (FR-018). */
    private fun clean(
        details: ItemDetails,
        base: String,
        testAddresses: TestPictureAddresses?,
    ): ItemDetails =
        details.copy(
            title = details.title?.let(::plainText),
            pictureUrl = details.pictureUrl?.let { picture(it, base, testAddresses) },
            durationSeconds = details.durationSeconds?.takeIf { it in 0..DURATION_MAX_SECONDS },
            wordCount = details.wordCount?.takeIf { it in 0..WORD_COUNT_MAX },
            author = details.author?.let(::plainText),
            siteName = details.siteName?.let(::plainText),
        )

    /** A title from outside (the system link preview), cleaned like any other (FR-018). */
    fun cleanTitle(text: String?): String? = text?.let(::plainText)

    /** Tags and scripts removed, entities decoded, control and direction-override characters removed. */
    private fun plainText(text: String): String? = ShareParser.clean(Html.text(text)).takeIf { it.isNotEmpty() }

    /** An absolute https picture address within the URL limit, or null. */
    private fun picture(
        raw: String,
        base: String,
        testAddresses: TestPictureAddresses?,
    ): String? {
        if (testAddresses?.allows(raw) == true) return raw
        val decoded = Html.decodeEntities(raw).trim()
        val baseParts = LinkNormalizer.parse(base) ?: return null
        val origin = "https://${baseParts.host}"
        val absolute =
            when {
                decoded.startsWith("//") -> "https:$decoded"
                decoded.startsWith("/") -> origin + decoded
                decoded.startsWith(
                    "http://",
                    ignoreCase = true,
                ) ||
                    decoded.startsWith("https://", ignoreCase = true) -> decoded
                decoded.contains(':') -> return null
                else -> origin + baseParts.path.substringBeforeLast('/', "") + "/" + decoded
            }
        val url = LookupPlanner.https(absolute)
        val parts = LinkNormalizer.parse(url) ?: return null
        val safe = parts.userInfo == null && LinkNormalizer.isPublicHost(parts.host)
        return url.takeIf { safe && it.length <= ShareParser.MAX_LINK_LENGTH && Validation.isAllowedUrl(it) }
    }

    private fun parseObject(text: String): JsonObject? = JsonLd.parse(text) as? JsonObject

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)
            ?.takeIf {
                it.isString
            }?.jsonPrimitive
            ?.contentOrNull
}
