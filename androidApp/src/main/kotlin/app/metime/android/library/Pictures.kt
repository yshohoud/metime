package app.metime.android.library

import android.content.Context
import app.metime.android.BuildVariantHooks
import app.metime.android.lookup.CheckedRedirects
import app.metime.android.lookup.OkHttpDetailsFetcher
import app.metime.core.capture.LinkNormalizer
import coil3.ComponentRegistry
import coil3.ImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.addLastModifiedToFileCacheKey
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.Path
import okio.buffer
import java.io.IOException

/**
 * The Library's picture loader for one core session (feature 002 research.md R5, FR-009, FR-009a,
 * FR-018). [shutdown] cancels every download and closes the connections, so nothing lands in the
 * cache after Erase.
 */
class PictureLoader(
    val imageLoader: ImageLoader,
    private val client: OkHttpClient,
) {
    /** Stops every download; with [clear] (before Erase) also empties the caches, as on iOS. */
    fun shutdown(clear: Boolean = false) {
        imageLoader.shutdown()
        // Coil cancels its coroutines, but a body already streaming only stops when its call does;
        // a caller's own request (the lock screen's artwork) isn't Coil's to cancel at all.
        client.dispatcher.cancelAll()
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
        // Emptied last, so no download still streaming lands in the cache afterwards.
        if (clear) {
            imageLoader.memoryCache?.clear()
            imageLoader.diskCache?.clear()
        }
    }
}

/**
 * Builds [PictureLoader]s. Requests go only to each item's own picture address (the core hands out
 * https addresses, plus test addresses in debug builds), carry no cookies, referrer or identifiers,
 * ask for uncompressed bodies and stop at 5 MB actually received. Compose asks for the card's size,
 * so pictures are downsampled while they're decoded.
 */
object Pictures {
    const val CACHE_BYTES = 100L * 1024 * 1024
    const val MAX_RESPONSE_BYTES = 5L * 1024 * 1024
    private const val MEMORY_SHARE = 0.15
    private const val MAX_REDIRECTS = 5

    /** The tests' local server (debug builds only), as the lookups allow it. */
    private val LOCAL_HOSTS = setOf("localhost", "127.0.0.1", "10.0.2.2")

    fun loader(
        context: Context,
        imageCacheDir: Path,
        extraComponents: ComponentRegistry.Builder.() -> Unit = {},
        allowLocalAddresses: Boolean = BuildVariantHooks.LOOKUP_ALLOWS_LOCAL_ADDRESSES,
    ): PictureLoader {
        val client =
            OkHttpClient
                .Builder()
                // OkHttp keeps no cookies unless given a cookie jar, and adds no referrer.
                .addInterceptor(PrivacyHeaders)
                // Every hop checked before it's connected to, and names resolved to public
                // addresses only (T099 review): a network interceptor runs after connecting.
                .followRedirects(false)
                .dns(OkHttpDetailsFetcher.PublicOnlyDns(allowLocalAddresses))
                .addInterceptor(
                    CheckedRedirects(
                        MAX_REDIRECTS,
                        allowed = { url ->
                            (allowLocalAddresses && url.host in LOCAL_HOSTS) ||
                                (url.isHttps && LinkNormalizer.isPublicHost(url.host))
                        },
                        refused = { IOException("Picture address not allowed") },
                    ),
                ).addNetworkInterceptor(SizeLimit)
                .build()
        val imageLoader =
            ImageLoader
                .Builder(context)
                .components {
                    add(OkHttpNetworkFetcherFactory(callFactory = { client }))
                    extraComponents()
                }
                // A kept picture replaced at the same path (an album's cover found online, feature 007)
                // is loaded again: Coil 3 leaves the file's time out of its cache key unless asked.
                .addLastModifiedToFileCacheKey(true)
                .memoryCache { MemoryCache.Builder().maxSizePercent(context, MEMORY_SHARE).build() }
                .diskCache {
                    DiskCache
                        .Builder()
                        .directory(imageCacheDir)
                        .maxSizeBytes(CACHE_BYTES)
                        .build()
                }.build()
        return PictureLoader(imageLoader, client)
    }

    /**
     * Only the headers a plain download needs; a neutral user agent (FR-018). Asking for an
     * uncompressed body means OkHttp never inflates one, so [SizeLimit] counts what's stored.
     */
    private object PrivacyHeaders : Interceptor {
        override fun intercept(chain: Interceptor.Chain): okhttp3.Response {
            val request =
                chain
                    .request()
                    .newBuilder()
                    .removeHeader("Cookie")
                    .removeHeader("Referer")
                    .header("User-Agent", "MeTime")
                    .header("Accept-Encoding", "identity")
                    .build()
            return chain.proceed(request)
        }
    }

    /** Stops a body once more than [MAX_RESPONSE_BYTES] have arrived, declared or not. */
    private object SizeLimit : Interceptor {
        override fun intercept(chain: Interceptor.Chain): okhttp3.Response {
            val response = chain.proceed(chain.request())
            val body = response.body
            if (body.contentLength() > MAX_RESPONSE_BYTES) {
                response.close()
                throw IOException("Picture larger than the limit")
            }
            val counted =
                object : ForwardingSource(body.source()) {
                    private var received = 0L

                    override fun read(
                        sink: Buffer,
                        byteCount: Long,
                    ): Long {
                        val read = super.read(sink, byteCount)
                        if (read > 0) {
                            received += read
                            if (received > MAX_RESPONSE_BYTES) throw IOException("Picture larger than the limit")
                        }
                        return read
                    }
                }
            return response
                .newBuilder()
                .body(counted.buffer().asResponseBody(body.contentType(), body.contentLength()))
                .build()
        }
    }
}
