package app.metime.android.lookup

import android.util.Log
import app.metime.core.capture.LinkNormalizer
import app.metime.core.lookup.FetchFailure
import app.metime.core.lookup.FetchResponse
import app.metime.core.lookup.LookupRequest
import app.metime.core.lookup.LookupStep
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.Buffer
import java.io.IOException
import java.io.InterruptedIOException
import java.net.Inet6Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Performs details lookups exactly as contracts/details-lookup.md says, and nothing else: no
 * cookies, no cache, no referrer, a neutral user agent, https-only redirects to public addresses,
 * a 10-second limit and a byte cap. It makes no decisions; the core does (Constitution VIII).
 */
class OkHttpDetailsFetcher(
    appVersion: String,
    private val allowLocalAddresses: Boolean,
    /** What identifies the app; services whose rules ask for a contact get one (feature 007 R14). */
    private val userAgent: String = "MeTime/$appVersion",
    /** Album cover lookups send only what the constitution lists: no Accept-Language. */
    private val sendLanguage: Boolean = true,
    /**
     * Let OkHttp ask for gzip and unpack it (album cover lookups, as Wikimedia asks). Safe with the
     * byte cap: OkHttp unpacks before [readCapped] reads, so the cap counts the unpacked body and a
     * small download that unpacks to far more is still cut there. Off for details lookups, which
     * keep asking for the body as it is (their behaviour doesn't change).
     */
    private val negotiateEncoding: Boolean = false,
) {
    private val client: OkHttpClient =
        OkHttpClient
            .Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .callTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .dns(PublicOnlyDns(allowLocalAddresses))
            // No cookie jar and no cache: OkHttp keeps neither unless given one.
            .build()

    suspend fun fetch(request: LookupRequest): FetchResponse =
        withContext(Dispatchers.IO) {
            val calls = Calls()
            // A blocking execute() ignores cancellation: cancelling the lookup cancels its call, which
            // ends the wait for headers or body at once (review L1). The result is then dropped.
            val watcher =
                launch(start = CoroutineStart.UNDISPATCHED) {
                    try {
                        awaitCancellation()
                    } finally {
                        calls.cancel()
                    }
                }
            try {
                fetchBlocking(request, calls)
            } finally {
                calls.finish()
                watcher.cancel()
            }
        }

    private fun fetchBlocking(
        request: LookupRequest,
        calls: Calls,
    ): FetchResponse =
        try {
            // One 10-second limit for the whole step, redirects included (batch 3 review M8).
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS)
            follow(request, request.url, redirectsLeft = MAX_REDIRECTS, deadline = deadline, calls = calls)
        } catch (e: BlockedAddress) {
            Log.i(TAG, "Lookup blocked: ${e::class.simpleName}")
            FetchResponse.Failure(FetchFailure.BLOCKED_REDIRECT)
        } catch (e: InterruptedIOException) {
            Log.i(TAG, "Lookup timed out: ${e::class.simpleName}")
            FetchResponse.Failure(FetchFailure.TIMEOUT)
        } catch (e: IOException) {
            Log.i(TAG, "Lookup failed: ${e::class.simpleName}")
            FetchResponse.Failure(FetchFailure.NETWORK)
        }

    /** Requests [url], following up to [redirectsLeft] https redirects by hand. */
    private fun follow(
        request: LookupRequest,
        url: String,
        redirectsLeft: Int,
        deadline: Long,
        calls: Calls,
    ): FetchResponse {
        val httpUrl = url.toHttpUrlOrNull()?.takeIf(::isAllowed)
        val call = httpUrl?.let { calls.start(client.newCall(httpRequest(request, it))) } ?: return blocked
        val remaining = deadline - System.nanoTime()
        if (remaining <= 0) throw InterruptedIOException("lookup deadline")
        call.timeout().timeout(remaining, TimeUnit.NANOSECONDS)
        return call.execute().use { response ->
            val next = if (response.isRedirect) response.header("Location")?.let(httpUrl::resolve) else null
            when {
                !response.isRedirect -> read(request, httpUrl.toString(), response)
                next == null || redirectsLeft == 0 -> blocked
                else -> follow(request, next.toString(), redirectsLeft - 1, deadline, calls)
            }
        }
    }

    /**
     * https to a public host only. Address literals are checked here because OkHttp connects to
     * them without asking [PublicOnlyDns] (batch 3 review M3); names are checked when resolved.
     */
    private fun isAllowed(url: okhttp3.HttpUrl): Boolean =
        if (allowLocalAddresses && url.host in LOCAL_HOSTS) {
            true
        } else {
            url.isHttps && LinkNormalizer.isPublicHost(url.host)
        }

    private fun httpRequest(
        request: LookupRequest,
        url: okhttp3.HttpUrl,
    ): Request =
        Request
            .Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Accept", request.accept)
            .apply { if (sendLanguage) header("Accept-Language", acceptLanguage()) }
            // Without the header OkHttp asks for gzip itself and unpacks it (negotiateEncoding).
            .apply { if (!negotiateEncoding) header("Accept-Encoding", "identity") }
            .build()

    /** The body within the request's limits, or why it wasn't read. */
    private fun read(
        request: LookupRequest,
        url: String,
        response: okhttp3.Response,
    ): FetchResponse {
        val type = response.header("Content-Type")
        val picture = request.step == LookupStep.KEEP_PICTURE
        val wanted = if (picture) type?.startsWith("image/") == true else isText(type)
        val tooBig = picture && response.body.contentLength() > request.maxBytes
        val failure =
            when {
                response.isSuccessful && !wanted -> FetchFailure.NOT_TEXT
                tooBig -> FetchFailure.TOO_LARGE
                else -> null
            }
        if (failure != null) return FetchResponse.Failure(failure)
        val (bytes, truncated) = readCapped(response.body.source(), request.maxBytes)
        return if (picture && truncated) {
            FetchResponse.Failure(FetchFailure.TOO_LARGE)
        } else {
            FetchResponse.Body(url, response.code, type, bytes, truncated, retryAfterSeconds(response))
        }
    }

    /** The Retry-After header in seconds from now (delay-seconds or an HTTP-date), or null. */
    private fun retryAfterSeconds(response: okhttp3.Response): Long? {
        val value = response.header("Retry-After")?.trim() ?: return null
        value.toLongOrNull()?.let { return it.coerceAtLeast(0) }
        val date = response.headers.getDate("Retry-After") ?: return null
        return TimeUnit.MILLISECONDS.toSeconds(date.time - System.currentTimeMillis()).coerceAtLeast(0)
    }

    /** The call in flight, so a cancelled lookup can cancel it, and none starts after that. */
    private class Calls {
        private var current: Call? = null
        private var cancelled = false

        @Synchronized
        fun start(call: Call): Call {
            if (cancelled) throw IOException("Canceled")
            current = call
            return call
        }

        @Synchronized
        fun cancel() {
            if (!cancelled) current?.cancel()
            cancelled = true
        }

        /** Done: nothing left to cancel. */
        @Synchronized
        fun finish() {
            cancelled = true
            current = null
        }
    }

    private fun isText(type: String?): Boolean =
        type == null || type.startsWith("text/") || "json" in type || "xml" in type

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

    private fun acceptLanguage(): String =
        Locale
            .getDefault()
            .toLanguageTag()
            .let { "$it,*;q=0.5" }

    /** Resolves only to public addresses (contracts/details-lookup.md), except a local test server in debug builds. */
    internal class PublicOnlyDns(
        private val allowLocal: Boolean,
    ) : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val addresses = Dns.SYSTEM.lookup(hostname)
            if (allowLocal) return addresses
            val public = addresses.filterNot(Addresses::isPrivate)
            if (public.isEmpty()) throw BlockedAddress(hostname)
            return public
        }
    }

    /** Loopback, private (including IPv6 unique-local fc00::/7), link-local or unspecified. */
    private object Addresses {
        fun isPrivate(address: InetAddress): Boolean =
            address.isLoopbackAddress ||
                address.isSiteLocalAddress ||
                address.isLinkLocalAddress ||
                address.isAnyLocalAddress ||
                (address is Inet6Address && (address.address[0].toInt() and UNIQUE_LOCAL_MASK) == UNIQUE_LOCAL_PREFIX)

        const val UNIQUE_LOCAL_MASK = 0xFE
        const val UNIQUE_LOCAL_PREFIX = 0xFC
    }

    /** A host that resolves only to non-public addresses. */
    internal class BlockedAddress(
        host: String,
    ) : UnknownHostException("Not a public address (${host.length} characters)")

    internal companion object {
        const val TIMEOUT_SECONDS = 10L
        const val MAX_REDIRECTS = 5
        const val CHUNK = 8_192L
        const val TAG = "MeTime"
        val blocked = FetchResponse.Failure(FetchFailure.BLOCKED_REDIRECT)
        val LOCAL_HOSTS = setOf("localhost", "127.0.0.1", "10.0.2.2")
    }
}
