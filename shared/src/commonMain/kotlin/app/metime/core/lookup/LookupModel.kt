package app.metime.core.lookup

import app.metime.core.library.model.ContentItem
import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.Visibility

/** Which step of research.md R6 a lookup request is for. */
enum class LookupStep {
    /** Step 2: the source's public details service or embed page. */
    SOURCE_DETAILS,

    /** Step 3: the operating system's link-preview service (iOS only). */
    SYSTEM_LINK_PREVIEW,

    /** Step 4: the item's own page. */
    OWN_PAGE,

    /** Download and keep the picture already found (FR-015b). */
    KEEP_PICTURE,
}

/** One request for a platform's fetcher to perform (contracts/details-lookup.md). */
data class LookupRequest(
    val itemId: String,
    val step: LookupStep,
    /** https only; for [LookupStep.SYSTEM_LINK_PREVIEW], the item's link. */
    val url: String,
    val maxBytes: Long,
    val accept: String,
    val attempt: Int,
    /** What earlier steps of this attempt found (the core carries these; apps pass them back untouched). */
    val foundTitle: Boolean = false,
    val foundPicture: Boolean = false,
    val foundAnything: Boolean = false,
    val sawRetryableFailure: Boolean = false,
)

/** The outcome of one step, and the next step to run in this attempt, if any (research.md R6). */
data class LookupProgress(
    val result: LookupResult,
    val next: LookupRequest?,
)

/** Why a fetch failed, as the platform's fetcher reports it. Never carries a URL or site text. */
enum class FetchFailure {
    TIMEOUT,
    NETWORK,
    BLOCKED_REDIRECT,
    TOO_LARGE,
    NOT_TEXT,
}

/** What the platform's fetcher got back. */
sealed interface FetchResponse {
    class Body(
        val finalUrl: String,
        val status: Int,
        val contentType: String?,
        val bytes: ByteArray,
        val truncated: Boolean,
        /**
         * How long the server asked to be left alone (its Retry-After, in seconds), when it said;
         * only the album cover lookup reads it (feature 007 research R14).
         */
        val retryAfterSeconds: Long? = null,
    ) : FetchResponse

    data class Failure(
        val kind: FetchFailure,
    ) : FetchResponse

    /** iOS step 3: what the system link-preview service returned (image already encoded). */
    class SystemPreview(
        val title: String?,
        val image: ByteArray?,
    ) : FetchResponse
}

/** Details found for an item, before validation (FR-018). */
data class ItemDetails(
    val title: String? = null,
    val pictureUrl: String? = null,
    val durationSeconds: Long? = null,
    val wordCount: Long? = null,
    /** Set when the page shows the link is an article (research.md R6, kind upgrade). */
    val kind: ItemKind? = null,
    val author: String? = null,
    val siteName: String? = null,
    /** The identity key of where the link really leads, for duplicates (research.md R5). */
    val resolvedIdentityKey: String? = null,
    /** The feed the page announces, for "Follow as a blog" (feature 005 scenario 5.3). */
    val followableFeed: String? = null,
    /** Whether a signed-out visitor can see the item; null when the response doesn't say. */
    val visibility: Visibility? = null,
    /** Whether the source's embed player shows the item; null when the response doesn't say. */
    val embeddable: Boolean? = null,
) {
    /** Anything about the item itself, beyond whether it can be seen or embedded. */
    fun describesItem(): Boolean =
        title != null || pictureUrl != null || wordCount != null || durationSeconds != null || author != null

    /**
     * Whether this counts as finding something for the attempt: whether the item can be seen or
     * embedded alone doesn't end an attempt that still hasn't found anything else; anything more (a
     * picture, where the link leads) does.
     */
    fun isFinding(): Boolean = copy(visibility = null, embeddable = null) != ItemDetails()

    /**
     * [item]'s visibility once this is kept. The latest answer wins (an item can be made public or
     * private), except that a login page never outweighs Facebook's player having shown the item
     * signed out: Facebook also sends public pages' visitors to log in (review M2).
     */
    fun visibilityFor(item: ContentItem): Visibility? =
        if (visibility == Visibility.Private &&
            item.embeddable == true
        ) {
            item.visibility
        } else {
            visibility ?: item.visibility
        }
}

/** The outcome of one lookup attempt. */
sealed interface LookupResult {
    data class Found(
        val details: ItemDetails,
    ) : LookupResult

    data object NothingUsable : LookupResult

    data class Retry(
        val outcome: String,
    ) : LookupResult

    /** 404 or 410: the content is gone; no more attempts. */
    data object Gone : LookupResult
}
