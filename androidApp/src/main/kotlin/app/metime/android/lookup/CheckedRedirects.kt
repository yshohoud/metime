package app.metime.android.lookup

import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import java.io.IOException

/**
 * Follows a call's redirects itself, checking every address before any connection is made
 * (T099 review): a network interceptor only sees a request once OkHttp has connected, and an
 * address literal never reaches [OkHttpDetailsFetcher.PublicOnlyDns]. The client must not follow
 * redirects itself. A redirect to another origin drops the Authorization header; at most
 * [maxRedirects] are followed.
 */
internal class CheckedRedirects(
    private val maxRedirects: Int,
    private val allowed: (HttpUrl) -> Boolean,
    private val refused: (HttpUrl) -> IOException,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        var request = chain.request()
        var hops = 0
        while (true) {
            if (!allowed(request.url)) throw refused(request.url)
            val response = chain.proceed(request)
            val next = if (response.isRedirect) response.header("Location")?.let(request.url::resolve) else null
            if (next == null) return response
            response.close()
            if (hops++ >= maxRedirects) throw refused(next)
            request = redirected(request, next)
        }
    }

    private fun redirected(
        request: Request,
        next: HttpUrl,
    ): Request {
        val sameOrigin =
            next.scheme == request.url.scheme && next.host == request.url.host && next.port == request.url.port
        return request
            .newBuilder()
            .url(next)
            .apply { if (!sameOrigin) removeHeader("Authorization") }
            .build()
    }
}
