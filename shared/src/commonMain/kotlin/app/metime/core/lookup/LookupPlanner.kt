package app.metime.core.lookup

import app.metime.core.feed.TestPictureAddresses
import app.metime.core.library.model.ContentItem
import app.metime.core.library.model.ItemKind
import kotlin.math.PI

/**
 * Which places to ask about an item, in order, and the exact requests (research.md R6,
 * contracts/details-lookup.md). Only the item's own address, its source's own public details
 * address, or the system link-preview service (where the platform has one).
 */
class LookupPlanner(
    private val hasSystemPreview: Boolean,
    /** Test addresses kept as they are (debug builds and tests only, invariant 15). */
    private val testAddresses: TestPictureAddresses? = null,
) {
    /** What the planner needs to know about an item. */
    data class Target(
        val itemId: String,
        val source: String,
        val kind: ItemKind,
        val url: String,
        val identityKey: String?,
    ) {
        companion object {
            fun of(item: ContentItem) = Target(item.id, item.source, item.kind, item.url.orEmpty(), item.identityKey)
        }
    }

    /** The next step of [after]'s attempt that applies, carrying what the attempt found so far. */
    fun next(
        target: Target,
        after: LookupRequest,
    ): LookupRequest? {
        val steps = steps(target)
        return steps
            .drop(steps.indexOf(after.step) + 1)
            .firstNotNullOfOrNull { request(target, it, after.attempt) }
            ?.copy(
                foundTitle = after.foundTitle,
                foundPicture = after.foundPicture,
                foundAnything = after.foundAnything,
                sawRetryableFailure = after.sawRetryableFailure,
            )
    }

    fun steps(target: Target): List<LookupStep> =
        listOfNotNull(
            LookupStep.SOURCE_DETAILS.takeIf { sourceUrl(target) != null },
            LookupStep.SYSTEM_LINK_PREVIEW.takeIf { hasSystemPreview },
            LookupStep.OWN_PAGE,
        )

    /** The request for [step], or null when that step doesn't apply to [target]. */
    fun request(
        target: Target,
        step: LookupStep,
        attempt: Int,
    ): LookupRequest? =
        when (step) {
            LookupStep.SOURCE_DETAILS ->
                sourceUrl(target)?.let { (url, max) ->
                    LookupRequest(target.itemId, step, url, max, ACCEPT_TEXT, attempt)
                }
            LookupStep.SYSTEM_LINK_PREVIEW ->
                if (hasSystemPreview) LookupRequest(target.itemId, step, target.url, 0, ACCEPT_TEXT, attempt) else null
            LookupStep.OWN_PAGE ->
                LookupRequest(
                    target.itemId,
                    step,
                    upgrade(if (target.source == "facebook") facebookWww(target.url) else target.url),
                    PAGE_MAX,
                    ACCEPT_TEXT,
                    attempt,
                )
            LookupStep.KEEP_PICTURE -> null
        }

    /** The request that downloads a found picture to keep it (FR-015b). */
    fun pictureRequest(
        itemId: String,
        pictureUrl: String,
        attempt: Int,
    ): LookupRequest =
        LookupRequest(itemId, LookupStep.KEEP_PICTURE, upgrade(pictureUrl), PICTURE_MAX, ACCEPT_IMAGE, attempt)

    /**
     * Facebook's post page on www: signed-out requests to its mobile site (m., mbasic.) and the bare
     * domain end on a login page instead (seen 2026-12-09).
     */
    private fun facebookWww(url: String): String = facebookHost.replace(url) { "${it.groupValues[1]}www.facebook.com" }

    private val facebookHost =
        Regex("""^(https?://)(?:m\.|mbasic\.|web\.|touch\.)?facebook\.com(?=[/:?#]|$)""", RegexOption.IGNORE_CASE)

    /** The source's own details address for [target] and its size limit, or null when it has none. */
    private fun upgrade(url: String): String = if (testAddresses?.allows(url) == true) url else https(url)

    private fun sourceUrl(target: Target): Pair<String, Long>? {
        val key = target.identityKey ?: return null
        return sources[target.source]?.invoke(target, key)
    }

    private val sources: Map<String, (Target, String) -> Pair<String, Long>?> =
        mapOf(
            "youtube" to {
                t,
                key,
                ->
                oEmbed("https://www.youtube.com/oembed?url=", "&format=json", t, key, "youtube:")
            },
            "tiktok" to { t, key -> oEmbed("https://www.tiktok.com/oembed?url=", "", t, key, "tiktok:") },
            "spotify" to { t, key -> oEmbed("https://open.spotify.com/oembed?url=", "", t, key, "spotify:") },
            "x" to
                {
                    _,
                    key,
                    ->
                    idAfter(key, "x:")?.let { "$X_SYNDICATION?id=$it&token=${xToken(it)}&lang=en" to OEMBED_MAX }
                },
            "instagram" to { t, key ->
                idAfter(key, "instagram:")?.let {
                    val kind = if (t.kind == ItemKind.Video) "reel" else "p"
                    "https://www.instagram.com/$kind/$it/embed/captioned/" to EMBED_MAX
                }
            },
            "facebook" to { t, _ ->
                val plugin = if (t.kind == ItemKind.Video) "video" else "post"
                "https://www.facebook.com/plugins/$plugin.php?href=${encode(t.url)}" to EMBED_MAX
            },
            "threads" to { t, key ->
                val user = t.url.split('/').firstOrNull { it.startsWith("@") }
                val code = idAfter(key, "threads:")
                if (user != null &&
                    code != null
                ) {
                    "https://www.threads.com/$user/post/$code/embed" to EMBED_MAX
                } else {
                    null
                }
            },
        )

    private fun oEmbed(
        prefix: String,
        suffix: String,
        target: Target,
        key: String,
        keyPrefix: String,
    ): Pair<String, Long>? =
        if (key.startsWith(keyPrefix)) "$prefix${encode(target.url)}$suffix" to OEMBED_MAX else null

    private fun idAfter(
        key: String,
        prefix: String,
    ): String? = key.removePrefix(prefix).takeIf { key.startsWith(prefix) }

    companion object {
        const val OEMBED_MAX = 256L * 1024
        const val EMBED_MAX = 1024L * 1024
        const val PAGE_MAX = 2L * 1024 * 1024
        const val PICTURE_MAX = 5L * 1024 * 1024
        const val ACCEPT_TEXT = "text/html,application/xhtml+xml;q=0.9,application/json;q=0.8"
        const val ACCEPT_IMAGE = "image/avif,image/webp,image/png,image/jpeg,image/*;q=0.8"
        private const val BASE36 = 36
        private const val BYTE_MASK = 0xFF
        private const val NIBBLE = 4
        private const val NIBBLE_MASK = 0xF
        private const val HEX_DIGITS = "0123456789ABCDEF"
        private const val HTTP_PREFIX = "http://"
        private const val X_SYNDICATION = "https://cdn.syndication.twimg.com/tweet-result"
        private const val FRACTION_DIGITS = 11
        private const val ID_SCALE = 1e15

        /** `http` is asked for as `https` (the fetcher falls back only if the site has no https). */
        fun https(url: String): String =
            if (url.startsWith(HTTP_PREFIX, ignoreCase = true)) "https://" + url.substring(HTTP_PREFIX.length) else url

        /** RFC 3986 percent-encoding of a query value. */
        fun encode(value: String): String =
            buildString {
                value.encodeToByteArray().forEach { byte ->
                    val c = byte.toInt().toChar()
                    if (c.isLetterOrDigit() && byte >= 0 || c in "-._~") {
                        append(c)
                    } else {
                        val value = byte.toInt() and BYTE_MASK
                        append('%')
                        append(HEX_DIGITS[value shr NIBBLE])
                        append(HEX_DIGITS[value and NIBBLE_MASK])
                    }
                }
            }

        /**
         * The token X's own embed widget sends with a post id: (id / 1e15 * π) in base 36, without
         * zeros or the point. As of 2026-11-30 the service didn't check it (research.md R6).
         */
        fun xToken(id: String): String {
            val value = (id.toDoubleOrNull() ?: 0.0) / ID_SCALE * PI
            val whole = value.toLong()
            var fraction = value - whole
            val digits =
                buildString {
                    append(whole.toString(BASE36))
                    append('.')
                    repeat(FRACTION_DIGITS) {
                        fraction *= BASE36
                        val digit = fraction.toInt()
                        append(digit.toString(BASE36))
                        fraction -= digit
                    }
                }
            return digits.replace(Regex("(0+|\\.)"), "").ifEmpty { "a" }
        }
    }
}
