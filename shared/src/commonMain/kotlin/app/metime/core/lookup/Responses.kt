package app.metime.core.lookup

import app.metime.core.feed.TestPictureAddresses

/** What a fetcher's response means for a lookup step (research.md R6, FR-016). Pure. */
internal object Responses {
    private const val HTTP_NOT_FOUND = 404
    private const val HTTP_GONE = 410
    private const val HTTP_TOO_MANY = 429
    private const val HTTP_OK_FIRST = 200
    private const val HTTP_OK_LAST = 299
    private const val HTTP_SERVER_FIRST = 500
    private const val HTTP_SERVER_LAST = 599
    val HTTP_OK = HTTP_OK_FIRST..HTTP_OK_LAST
    private val HTTP_SERVER_ERRORS = HTTP_SERVER_FIRST..HTTP_SERVER_LAST

    fun interpret(
        source: String,
        request: LookupRequest,
        response: FetchResponse,
        testAddresses: TestPictureAddresses? = null,
    ): LookupResult =
        when (response) {
            is FetchResponse.Failure -> failure(response.kind)
            is FetchResponse.SystemPreview ->
                DetailsParser
                    .cleanTitle(response.title)
                    ?.let { if (source == "facebook") FacebookPage.previewTitle(it) else it }
                    ?.let { LookupResult.Found(ItemDetails(title = it)) }
                    ?: if (response.image != null) LookupResult.Found(ItemDetails()) else LookupResult.NothingUsable
            is FetchResponse.Body -> body(source, request, response, testAddresses)
        }

    fun failure(kind: FetchFailure): LookupResult =
        when (kind) {
            FetchFailure.TIMEOUT -> LookupResult.Retry("timeout")
            FetchFailure.NETWORK -> LookupResult.Retry("network")
            // A redirect to somewhere not allowed, or not a page: asking again won't help.
            FetchFailure.BLOCKED_REDIRECT, FetchFailure.TOO_LARGE, FetchFailure.NOT_TEXT -> LookupResult.NothingUsable
        }

    private fun body(
        source: String,
        request: LookupRequest,
        response: FetchResponse.Body,
        testAddresses: TestPictureAddresses?,
    ): LookupResult =
        when (response.status) {
            // Only the item's own page being gone ends the lookup; a source's service may just not serve it.
            HTTP_NOT_FOUND, HTTP_GONE ->
                if (request.step == LookupStep.OWN_PAGE) LookupResult.Gone else LookupResult.NothingUsable
            HTTP_TOO_MANY -> LookupResult.Retry("rate_limited")
            in HTTP_SERVER_ERRORS -> LookupResult.Retry("server")
            in HTTP_OK ->
                DetailsParser.parse(request.step, source, response, testAddresses)?.let { LookupResult.Found(it) }
                    ?: LookupResult.NothingUsable
            else -> LookupResult.NothingUsable
        }
}
