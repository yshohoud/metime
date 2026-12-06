package app.metime.core.lookup

import app.metime.core.library.model.ItemKind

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
)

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
