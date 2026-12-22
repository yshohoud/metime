package app.metime.android.music

import android.util.Log
import app.metime.android.lookup.OkHttpDetailsFetcher
import app.metime.core.lookup.FetchResponse
import app.metime.core.lookup.LookupRequest
import app.metime.core.lookup.LookupStep
import app.metime.core.music.MUSIC_COVER_CONTACT
import app.metime.core.music.MusicCoverFetcher
import app.metime.core.music.MusicCoverRequest

/**
 * Performs the core's album cover requests (feature 007 research R14) with the details lookup's
 * client: https to public addresses only, no cookies, no cache, no referrer, no language, and a user
 * agent naming the app and its public contact, as Wikimedia's rules ask. Nothing about the user.
 */
class MusicCoverHttp(
    appVersion: String,
    allowLocalAddresses: Boolean,
) : MusicCoverFetcher {
    private val http =
        OkHttpDetailsFetcher(
            appVersion,
            allowLocalAddresses,
            userAgent = "MeTime/$appVersion ($MUSIC_COVER_CONTACT)",
            sendLanguage = false,
            negotiateEncoding = true,
        )

    override suspend fun fetch(request: MusicCoverRequest): FetchResponse =
        http
            .fetch(
                LookupRequest(
                    itemId = "",
                    step = if (request.picture) LookupStep.KEEP_PICTURE else LookupStep.OWN_PAGE,
                    url = request.url,
                    maxBytes = request.maxBytes,
                    accept = request.accept,
                    attempt = 0,
                ),
            ).also { log(request, it) }

    /** Only what kind of request and how it ended: never the address, album or artist (Constitution X). */
    private fun log(
        request: MusicCoverRequest,
        response: FetchResponse,
    ) {
        val kind = if (request.picture) "picture" else "data"
        val status =
            when (response) {
                is FetchResponse.Body -> response.status.toString()
                is FetchResponse.Failure -> response.kind.toString()
                else -> response::class.simpleName
            }
        Log.i(TAG, "Cover request ($kind): $status")
    }

    private companion object {
        const val TAG = "MusicCovers"
    }
}
