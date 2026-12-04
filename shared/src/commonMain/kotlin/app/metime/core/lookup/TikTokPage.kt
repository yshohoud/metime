package app.metime.core.lookup

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/** Reading a TikTok video page for [DetailsParser] (TikTok's oEmbed gives no title or cover any more). */
internal object TikTokPage {
    /**
     * A TikTok video page: its `<title>` is always "TikTok - Make Your Day", so the details come from
     * the data block TikTok includes for its own scripts (undocumented, seen 2026-12-02): the caption,
     * the poster's display name (else handle), the cover and the length. Without that block only the
     * page's picture tags are used.
     */
    fun details(
        html: String,
        page: ItemDetails,
    ): ItemDetails {
        val fromPage = page.copy(title = null)
        val item = item(html) ?: return fromPage
        val author = item["author"] as? JsonObject
        val video = item["video"] as? JsonObject
        return ItemDetails(
            title = item.string("desc")?.trim()?.takeIf { it.isNotEmpty() },
            pictureUrl = video?.string("cover") ?: video?.string("originCover") ?: fromPage.pictureUrl,
            durationSeconds = (video?.get("duration") as? JsonPrimitive)?.longOrNull?.takeIf { it > 0 },
            author =
                author?.string("nickname")?.trim()?.takeIf { it.isNotEmpty() }
                    ?: author?.string("uniqueId")?.trim()?.takeIf { it.isNotEmpty() },
            siteName = "TikTok",
        )
    }

    private fun item(html: String): JsonObject? {
        val json = data.find(html)?.groupValues?.get(1) ?: return null
        val root =
            try {
                Json.parseToJsonElement(json) as? JsonObject
            } catch (_: SerializationException) {
                null
            } ?: return null
        val scope = root["__DEFAULT_SCOPE__"] as? JsonObject
        val detail = scope?.get("webapp.video-detail") as? JsonObject
        val info = detail?.get("itemInfo") as? JsonObject
        return info?.get("itemStruct") as? JsonObject
    }

    private val data =
        Regex("""<script id="__UNIVERSAL_DATA_FOR_REHYDRATION__"[^>]*>(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)
            ?.takeIf {
                it.isString
            }?.contentOrNull
}
