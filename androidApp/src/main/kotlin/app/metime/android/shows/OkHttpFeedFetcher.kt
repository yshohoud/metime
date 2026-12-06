package app.metime.android.shows

import android.util.Log
import app.metime.android.lookup.OkHttpDetailsFetcher
import app.metime.core.capture.LinkNormalizer
import app.metime.core.shows.FeedFetch
import app.metime.core.shows.FeedFetchFailure
import app.metime.core.shows.FeedResponse
import app.metime.core.shows.FeedSignIn
import app.metime.core.shows.FetchPurpose
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.Buffer
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlin.coroutines.resumeWithException

/**
 * Performs the feed requests the core plans (contracts/feed-fetch.md F1–F3, F8), exactly as planned
 * and nothing else: https only (http to a local test server in debug builds), at most five redirects
 * that stay https and public, no cookies, cache or referrer, 30 s (10 s for Apple's lookup), a byte
 * cap. The `Authorization` header goes only to the host the core named, never across a redirect to
 * another host. It decides nothing (Constitution VIII).
 */
class OkHttpFeedFetcher(
    private val appVersion: String,
    private val allowLocalAddresses: Boolean,
) {
    private val client: OkHttpClient =
        OkHttpClient
            .Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .dns(OkHttpDetailsFetcher.PublicOnlyDns(allowLocalAddresses))
            // No cookie jar and no cache: OkHttp keeps neither unless given one.
            .build()

    suspend fun fetch(fetch: FeedFetch): FeedResponse =
        withContext(Dispatchers.IO) {
            val seconds = if (fetch.purpose == FetchPurpose.APPLE_LOOKUP) LOOKUP_SECONDS else FEED_SECONDS
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds)
            try {
                follow(fetch, fetch.url, Hops(), deadline)
            } catch (e: OkHttpDetailsFetcher.BlockedAddress) {
                Log.i(TAG, "Feed request blocked: ${e::class.simpleName}")
                FeedResponse.Failure(FeedFetchFailure.BLOCKED_REDIRECT)
            } catch (e: InterruptedIOException) {
                Log.i(TAG, "Feed request timed out: ${e::class.simpleName}")
                FeedResponse.Failure(FeedFetchFailure.TIMEOUT)
            } catch (e: SSLException) {
                Log.i(TAG, "Feed request not secure: ${e::class.simpleName}")
                FeedResponse.Failure(FeedFetchFailure.INSECURE)
            } catch (e: UnknownHostException) {
                Log.i(TAG, "Feed host not found: ${e::class.simpleName}")
                FeedResponse.Failure(FeedFetchFailure.NETWORK)
            } catch (e: ConnectException) {
                Log.i(TAG, "Feed host unreachable: ${e::class.simpleName}")
                FeedResponse.Failure(FeedFetchFailure.NETWORK)
            } catch (e: IOException) {
                ensureActive() // A call cancelled because its check stopped isn't a network failure.
                Log.i(TAG, "Feed request failed: ${e::class.simpleName}")
                FeedResponse.Failure(FeedFetchFailure.NETWORK)
            }
        }

    /** Redirects followed so far, and whether every one was permanent (301/308). */
    private class Hops(
        val count: Int = 0,
        val permanent: Boolean = true,
    )

    private suspend fun follow(
        fetch: FeedFetch,
        url: String,
        hops: Hops,
        deadline: Long,
    ): FeedResponse {
        val httpUrl = url.toHttpUrlOrNull()?.takeIf(::isAllowed) ?: return blockedOrInsecure(hops)
        val remaining = deadline - System.nanoTime()
        if (remaining <= 0) throw InterruptedIOException("feed deadline")
        val call = client.newCall(request(fetch, httpUrl))
        call.timeout().timeout(remaining, TimeUnit.NANOSECONDS)
        return call.await().use { response ->
            val next = if (response.isRedirect) response.header("Location")?.let(httpUrl::resolve) else null
            when {
                !response.isRedirect -> read(fetch, httpUrl.toString(), response, hops)
                next == null || hops.count >= MAX_REDIRECTS -> FeedResponse.Failure(FeedFetchFailure.BLOCKED_REDIRECT)
                else -> {
                    val permanent = hops.permanent && response.code in PERMANENT
                    follow(fetch, next.toString(), Hops(hops.count + 1, permanent), deadline)
                }
            }
        }
    }

    /**
     * The response, or the call cancelled when its check stops (MeTime left the screen, Erase): a
     * blocking `execute` went on for up to 30 s (T099 review).
     */
    private suspend fun Call.await(): Response =
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { cancel() }
            enqueue(
                object : Callback {
                    override fun onResponse(
                        call: Call,
                        response: Response,
                    ) = continuation.resume(response) { _, value, _ -> value.close() }

                    override fun onFailure(
                        call: Call,
                        e: IOException,
                    ) = continuation.resumeWithException(e)
                },
            )
        }

    /** The first address isn't allowed: insecure; a redirect to one: blocked. */
    private fun blockedOrInsecure(hops: Hops) =
        FeedResponse.Failure(if (hops.count == 0) FeedFetchFailure.INSECURE else FeedFetchFailure.BLOCKED_REDIRECT)

    /** The request as contracts/feed-fetch.md "How" says. */
    internal fun request(
        fetch: FeedFetch,
        url: HttpUrl,
    ): Request =
        Request
            .Builder()
            .url(url)
            .header("User-Agent", "MeTime/$appVersion")
            .header("Accept", fetch.accept)
            .header("Accept-Language", acceptLanguage())
            .header("Accept-Encoding", "identity")
            .apply {
                // A feed's own validators are sent back only if they can be (an ETag in UTF-8 would
                // make OkHttp throw on every check: US6 review); without them it's a full read.
                fetch.ifNoneMatch?.takeIf(::isSendable)?.let { header("If-None-Match", it) }
                fetch.ifModifiedSince?.takeIf(::isSendable)?.let { header("If-Modified-Since", it) }
                // Credentials only to the host and port they were stored for, so never across a
                // redirect (R5, invariant 23); one that can't be sent leaves the 401 to say so.
                val authorization = fetch.authorization?.takeIf(::isSendable)
                if (authorization != null &&
                    FeedSignIn.origin(url.toString()) == fetch.authorizationHost?.lowercase()
                ) {
                    header("Authorization", authorization)
                }
            }.build()

    private fun read(
        fetch: FeedFetch,
        url: String,
        response: okhttp3.Response,
        hops: Hops,
    ): FeedResponse {
        val (bytes, truncated) = readCapped(response.body.source(), fetch.maxBytes)
        return FeedResponse.Body(
            finalUrl = url,
            status = response.code,
            contentType = response.header("Content-Type"),
            etag = response.header("ETag"),
            lastModified = response.header("Last-Modified"),
            wwwAuthenticate = response.headers("WWW-Authenticate"),
            permanentRedirect = hops.count > 0 && hops.permanent,
            bytes = bytes,
            truncated = truncated,
        )
    }

    /** Reads up to [max] bytes; stops and reports truncation beyond that (the connection is closed). */
    private fun readCapped(
        source: okio.BufferedSource,
        max: Long,
    ): Pair<ByteArray, Boolean> {
        val buffer = Buffer()
        while (buffer.size <= max) {
            if (source.read(buffer, CHUNK) == -1L) return buffer.readByteArray() to false
        }
        return buffer.readByteArray(max) to true
    }

    /** https to a public host with no user in the address (a redirect can't smuggle one in). */
    private fun isAllowed(url: HttpUrl): Boolean =
        url.username.isEmpty() &&
            url.password.isEmpty() &&
            (
                (allowLocalAddresses && url.host in OkHttpDetailsFetcher.LOCAL_HOSTS) ||
                    (url.isHttps && LinkNormalizer.isPublicHost(url.host))
            )

    private fun acceptLanguage(): String {
        val tags = Locale.getDefault().toLanguageTag()
        return "$tags,*;q=0.5"
    }

    internal companion object {
        /** What OkHttp accepts in a header value: tab and visible ASCII. */
        fun isSendable(value: String): Boolean = value.all { it == '\t' || it in ' '..'~' }

        private const val FEED_SECONDS = 30L
        private const val LOOKUP_SECONDS = 10L
        private const val MAX_REDIRECTS = 5
        private const val CHUNK = 8_192L
        private const val TAG = "MeTime"
        private val PERMANENT = setOf(301, 308)
    }
}
