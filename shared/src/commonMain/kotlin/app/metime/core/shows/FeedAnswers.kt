package app.metime.core.shows

/** What a fetcher's answer means, before and after its body is read (contracts/feed-fetch.md, T019). */
internal object FeedAnswers {
    private const val HTTP_OK = 200
    private const val HTTP_OK_END = 299
    private const val HTTP_NOT_MODIFIED = 304
    private const val HTTP_UNAUTHORIZED = 401
    private const val HTTP_FORBIDDEN = 403
    private const val HTTP_NOT_FOUND = 404
    private const val HTTP_GONE = 410

    /** What an answer means before its body is read (contracts/feed-fetch.md, T019). */
    fun outcomeOf(response: FeedResponse): CheckOutcome =
        when (response) {
            FeedResponse.Offline -> CheckOutcome.NETWORK
            is FeedResponse.Failure ->
                when (response.kind) {
                    FeedFetchFailure.TIMEOUT, FeedFetchFailure.NETWORK -> CheckOutcome.NETWORK
                    FeedFetchFailure.BLOCKED_REDIRECT, FeedFetchFailure.INSECURE -> CheckOutcome.INSECURE
                }
            is FeedResponse.Body -> outcomeOfBody(response)
        }

    /** Where the feed now lives, if it moved for good (FR-063): a permanent redirect, else `itunes:new-feed-url`. */
    fun movedTo(
        feedUrl: String,
        body: FeedResponse.Body,
        feed: ParsedFeed,
    ): String? {
        val redirected = body.finalUrl.takeIf { body.permanentRedirect && it != feedUrl }?.let(FeedUrls::https)
        return redirected ?: feed.newFeedUrl?.takeIf { it != feedUrl && it != body.finalUrl }
    }

    private fun outcomeOfBody(response: FeedResponse.Body): CheckOutcome =
        when {
            !response.finalUrl.startsWith("https://") -> CheckOutcome.INSECURE
            response.status == HTTP_NOT_MODIFIED -> CheckOutcome.NOT_MODIFIED
            response.status == HTTP_UNAUTHORIZED -> CheckOutcome.SIGN_IN_FAILED
            response.status == HTTP_FORBIDDEN && response.wwwAuthenticate.isNotEmpty() -> CheckOutcome.SIGN_IN_FAILED
            response.status == HTTP_NOT_FOUND || response.status == HTTP_GONE -> CheckOutcome.GONE
            response.status !in HTTP_OK..HTTP_OK_END -> CheckOutcome.SERVER_ERROR
            response.truncated -> CheckOutcome.TOO_LARGE
            else -> CheckOutcome.OK
        }
}
