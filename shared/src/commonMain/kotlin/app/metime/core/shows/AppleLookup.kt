package app.metime.core.shows

import app.metime.core.capture.LinkNormalizer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.concurrent.Volatile

/**
 * Apple's public podcast lookup for an Apple Podcasts show link (research R6,
 * contracts/feed-fetch.md F3): the show's id goes out, its feed address comes back. Nothing else
 * is sent: no account, no install identifier, no country.
 */
internal object AppleLookup {
    /** `feed_show.pending_lookup` for an Apple show (data-model.md). */
    const val PREFIX = "apple_podcasts:"

    /** contracts/feed-fetch.md F3 size cap. */
    const val MAX_BYTES = 256L * 1_024
    const val ACCEPT = "application/json"

    private val digits = Regex("^[0-9]{1,20}$")

    /**
     * A local stand-in for Apple's service (UI tests), used only while it's a test address
     * ([FeedUrls.testAddresses]); set through [app.metime.core.AppCore.testAppleLookup], never in release.
     */
    @Volatile
    var testBase: String? = null

    fun pending(appleId: String): String = PREFIX + appleId

    /** The lookup address for a `pending_lookup` value, or null when it isn't one. */
    fun url(pendingLookup: String): String? =
        pendingLookup
            .removePrefix(PREFIX)
            .takeIf { pendingLookup.startsWith(PREFIX) && digits.matches(it) }
            ?.let { "${base()}/lookup?id=$it&entity=podcast" }

    private fun base(): String =
        testBase?.trimEnd('/')?.takeIf { FeedUrls.isTestAddress("$it/") } ?: "https://itunes.apple.com"

    /** The first result's feed address, upgraded to https, or null when the answer names none. */
    fun feedUrl(bytes: ByteArray): String? {
        val root =
            try {
                Json.parseToJsonElement(bytes.decodeToString()) as? JsonObject
            } catch (_: SerializationException) {
                null
            } ?: return null
        val results = root["results"] as? JsonArray ?: return null
        return results.firstNotNullOfOrNull { result ->
            ((result as? JsonObject)?.get("feedUrl") as? JsonPrimitive)
                ?.takeIf { it.isString }
                ?.content
                ?.let(FeedUrls::https)
                // A public site only: never the user's own network (US5 review).
                ?.takeIf {
                    FeedUrls.isTestAddress(it) ||
                        LinkNormalizer.parse(it)?.host?.let(LinkNormalizer::isPublicHost) == true
                }
        }
    }
}
