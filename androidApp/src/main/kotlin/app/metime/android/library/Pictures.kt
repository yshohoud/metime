package app.metime.android.library

import android.content.Context
import coil3.ComponentRegistry
import coil3.ImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import okio.Path
import java.io.IOException

/**
 * The Library's picture loader (feature 002 research.md R5, FR-009, FR-009a, FR-018). One per
 * core session: shutting the session down cancels every download, so nothing lands in the cache
 * after Erase.
 *
 * Requests go only to each item's own picture address (the core hands out https addresses, plus
 * local test addresses in debug builds), carry no cookies, referrer or identifiers, and are
 * limited to 5 MB. Compose asks for the card's size, so pictures are downsampled while they're
 * decoded and a huge picture never becomes a huge bitmap.
 */
object Pictures {
    const val CACHE_BYTES = 100L * 1024 * 1024
    const val MAX_RESPONSE_BYTES = 5L * 1024 * 1024
    private const val MEMORY_SHARE = 0.15

    fun loader(
        context: Context,
        imageCacheDir: Path,
        extraComponents: ComponentRegistry.Builder.() -> Unit = {},
    ): ImageLoader {
        val client =
            OkHttpClient
                .Builder()
                // OkHttp keeps no cookies unless given a cookie jar, and adds no referrer.
                .addNetworkInterceptor(PrivacyHeaders)
                .addNetworkInterceptor(SizeLimit)
                .build()
        return ImageLoader
            .Builder(context)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { client }))
                extraComponents()
            }.memoryCache { MemoryCache.Builder().maxSizePercent(context, MEMORY_SHARE).build() }
            .diskCache {
                DiskCache
                    .Builder()
                    .directory(imageCacheDir)
                    .maxSizeBytes(CACHE_BYTES)
                    .build()
            }.build()
    }

    /** Only the headers a plain download needs; a neutral user agent (FR-018). */
    private object PrivacyHeaders : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val request =
                chain
                    .request()
                    .newBuilder()
                    .removeHeader("Cookie")
                    .removeHeader("Referer")
                    .header("User-Agent", "MeTime")
                    .build()
            return chain.proceed(request)
        }
    }

    /** Refuses responses over [MAX_RESPONSE_BYTES], declared or not. */
    private object SizeLimit : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val response = chain.proceed(chain.request())
            val declared = response.body.contentLength()
            val tooBig =
                if (declared >= 0) {
                    declared > MAX_RESPONSE_BYTES
                } else {
                    response.peekBody(MAX_RESPONSE_BYTES + 1).contentLength() > MAX_RESPONSE_BYTES
                }
            if (tooBig) {
                response.close()
                throw IOException("Picture larger than the limit")
            }
            return response
        }
    }
}
