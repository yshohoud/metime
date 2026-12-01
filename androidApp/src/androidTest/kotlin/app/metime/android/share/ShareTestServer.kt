package app.metime.android.share

import android.graphics.Bitmap
import android.graphics.Color
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okio.Buffer
import java.io.ByteArrayOutputStream
import java.util.concurrent.CopyOnWriteArrayList

/** A local site for share and lookup tests: an article page with a picture, and the picture. */
class ShareTestServer {
    val server = MockWebServer()
    val requests = CopyOnWriteArrayList<RecordedRequest>()
    var failPages = false

    private val jpeg: ByteArray by lazy {
        val bitmap =
            Bitmap
                .createBitmap(
                    1_600,
                    900,
                    Bitmap.Config.ARGB_8888,
                ).apply { eraseColor(Color.rgb(40, 90, 200)) }
        ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    }

    fun start() {
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    requests += request
                    val path = request.url.encodedPath
                    return when {
                        path.startsWith("/article") && failPages -> MockResponse.Builder().code(503).build()
                        // A redirect to a private address (batch 3 review M3): must never be followed.
                        path.startsWith("/to-private") ->
                            MockResponse
                                .Builder()
                                .code(302)
                                .addHeader("Location", "https://10.0.0.1/a")
                                .build()
                        path.startsWith("/article") ->
                            MockResponse
                                .Builder()
                                .addHeader("Content-Type", "text/html; charset=utf-8")
                                .body(page(server.url("/picture.jpg").toString()))
                                .build()
                        path == "/picture.jpg" ->
                            MockResponse
                                .Builder()
                                .addHeader(
                                    "Content-Type",
                                    "image/jpeg",
                                ).body(Buffer().write(jpeg))
                                .build()
                        else -> MockResponse.Builder().code(404).build()
                    }
                }
            }
        server.start()
    }

    fun url(path: String): String = server.url(path).toString()

    fun close() = server.close()

    private fun page(picture: String) =
        """
        <html><head><title>Why Slow Mornings Matter</title>
        <meta property="og:image" content="$picture"></head>
        <body><article><p>Mornings set the tone.</p></article></body></html>
        """.trimIndent()
}
