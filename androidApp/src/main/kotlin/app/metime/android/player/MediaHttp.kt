package app.metime.android.player

import app.metime.android.lookup.CheckedRedirects
import app.metime.android.lookup.OkHttpDetailsFetcher
import app.metime.android.shows.OkHttpFeedFetcher
import app.metime.core.capture.LinkNormalizer
import app.metime.core.shows.Credentials
import app.metime.core.shows.FeedSignIn
import okhttp3.Authenticator
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import java.util.concurrent.TimeUnit

/**
 * The episode file's requests (contracts/feed-fetch.md F6): no cookies or cache (OkHttp keeps
 * neither unless given one), https to public hosts only on every hop, checked before connecting
 * ([CheckedRedirects]; host names also by [OkHttpDetailsFetcher.PublicOnlyDns]), at most 5
 * redirects, and the show's credentials only as [signIn] says.
 */
internal object MediaHttp {
    private const val TIMEOUT_SECONDS = 30L
    private const val MAX_REDIRECTS = 5

    fun client(
        signIn: FeedHostAuthenticator?,
        allowLocalAddresses: Boolean,
    ): OkHttpClient =
        OkHttpClient
            .Builder()
            .dns(OkHttpDetailsFetcher.PublicOnlyDns(allowLocalAddresses))
            .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .followRedirects(false)
            // Every hop is checked before it's connected to, and the sixth redirect ends it.
            .addInterceptor(
                CheckedRedirects(
                    MAX_REDIRECTS,
                    allowed = { isAllowed(it, allowLocalAddresses) },
                    refused = { OkHttpDetailsFetcher.BlockedAddress(it.host) },
                ),
            )
            // [CheckedRedirects] drops the Authorization header on a redirect to another origin.
            .apply { if (signIn != null) authenticator(signIn) }
            .build()

    /** https to a public host (debug builds: also the UI tests' loopback server). */
    private fun isAllowed(
        url: HttpUrl,
        allowLocalAddresses: Boolean,
    ): Boolean =
        (allowLocalAddresses && url.host in OkHttpDetailsFetcher.LOCAL_HOSTS) ||
            (url.isHttps && LinkNormalizer.isPublicHost(url.host))
}

/**
 * Answers a private episode file's sign-in challenge (feature 005 T085, research R5, R9) with the
 * core's rules ([FeedSignIn]: Basic or Digest, the strongest offered): only for the feed's own host
 * and port, only over https, only after the server asked, and once: a second 401 means the
 * credentials were turned down. A file on any other host (a CDN after a redirect) never gets them.
 */
class FeedHostAuthenticator(
    /** The origin the credentials were kept for: "example.com", or "example.com:8443". */
    private val origin: String,
    private val credentials: Credentials,
    private val allowLocalAddresses: Boolean,
) : Authenticator {
    fun accepts(url: HttpUrl): Boolean {
        // Debug builds: the UI tests' loopback server is http; never in release.
        val loopback = allowLocalAddresses && url.host in OkHttpDetailsFetcher.LOCAL_HOSTS
        return (loopback || url.isHttps) && FeedSignIn.origin(url.toString()) == origin.lowercase()
    }

    override fun authenticate(
        route: Route?,
        response: Response,
    ): Request? {
        val request = response.request
        if (!accepts(request.url) || request.header(AUTHORIZATION) != null) return null
        val header =
            FeedSignIn
                .authorization(response.headers("WWW-Authenticate"), credentials, request.url.toString(), origin)
                ?.takeIf(OkHttpFeedFetcher::isSendable)
                ?: return null
        return request.newBuilder().header(AUTHORIZATION, header).build()
    }

    override fun toString(): String = "FeedHostAuthenticator(…)"

    private companion object {
        const val AUTHORIZATION = "Authorization"
    }
}
