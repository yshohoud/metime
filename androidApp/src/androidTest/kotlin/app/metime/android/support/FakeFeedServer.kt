package app.metime.android.support

import android.graphics.Bitmap
import android.graphics.Color
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okio.Buffer
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList

/**
 * A feed server on the emulator's loopback for the Android shows tests (feature 005 T078), the
 * same as the iOS one (T004). Serves:
 * - `/podcast.xml`: "Fake Mornings", audio episodes [episodes] (newest first), with an ETag: 304
 *   while they don't change; [unavailable] makes it answer 503;
 * - `/blog/`: a page announcing `/podcast.xml`; `/two/`: one announcing it and `/atom.xml`;
 *   `/plain/`: a page announcing no feed;
 * - `/private.xml` and `/private-audio/<n>.wav`: Basic sign-in, user "ana", password [password];
 * - `/atom.xml`: "Fake Notes", an Atom blog: a full post with a script canary and a link to
 *   `/plain/`, and a summary-only post;
 * - `/feed.xml`: the same podcast at an address shared as a feed; `/lookup?…`: Apple's lookup's
 *   stand-in naming `/feed.xml`;
 * - `/audio/<n>.wav`: a minute of silence, with byte ranges;
 * - `/art.png`: a small square picture (an episode's artwork);
 * anything else: 404. Records every request.
 */
class FakeFeedServer {
    private val server = MockWebServer()
    private val wav = silence(SECONDS)
    private val artwork: ByteArray by lazy {
        val picture = Bitmap.createBitmap(ARTWORK_PX, ARTWORK_PX, Bitmap.Config.ARGB_8888)
        picture.eraseColor(Color.rgb(81, 94, 231))
        ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    /** The podcast's episode numbers (1–31). */
    @Volatile
    var episodes: List<Int> = listOf(1, 2, 3)

    @Volatile
    var password = "right"

    /** The podcast's address answers 503 (a failed check). */
    @Volatile
    var unavailable = false

    val requests = CopyOnWriteArrayList<RecordedRequest>()

    /** By address, as the iOS tests do: "localhost" isn't a web address to the core (no dot). */
    val base: String
        get() =
            server
                .url("/")
                .newBuilder()
                .host("127.0.0.1")
                .build()
                .toString()
                .removeSuffix("/")

    fun url(path: String): String = base + path

    fun start() {
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    requests += request
                    return answer(request)
                }
            }
        server.start()
    }

    fun close() = server.close()

    /** The paths requested, in order. */
    fun paths(): List<String> = requests.mapNotNull { it.url.encodedPath }

    private fun answer(request: RecordedRequest): MockResponse {
        val path = request.url.encodedPath
        if (path == "/lookup" && request.url.encodedQuery != null) {
            val feed = "$base/feed.xml"
            return ok(
                """{"resultCount":1,"results":[{"collectionName":"Fake Mornings","feedUrl":"$feed"}]}""",
                "application/json",
            )
        }
        challenge(request)?.let { return it }
        if (path == "/art.png") return picture()
        return when {
            path == "/podcast.xml" || path == "/feed.xml" -> podcastAnswer(request, "Fake Mornings", "audio")
            path == "/private.xml" -> podcastAnswer(request, "Members' Mornings", "private-audio")
            isAudio(path) -> range(request.headers["Range"])
            path == "/atom.xml" -> ok(atomBlog(), "application/atom+xml; charset=utf-8")
            path == "/blog/" ->
                ok(
                    """<html><head><title>Morning notes</title>""" +
                        """<link rel="alternate" type="application/rss+xml" href="/podcast.xml"></head></html>""",
                    "text/html; charset=utf-8",
                )
            path == "/plain/" -> ok("<html><body><p>Hello</p></body></html>", "text/html")
            path == "/two/" ->
                ok(
                    """<html><head><title>Two feeds</title>""" +
                        """<link rel="alternate" type="application/rss+xml" title="Audio" href="/podcast.xml">""" +
                        """<link rel="alternate" type="application/atom+xml" title="Notes" href="/atom.xml">""" +
                        """</head></html>""",
                    "text/html; charset=utf-8",
                )
            else -> MockResponse.Builder().code(404).build()
        }
    }

    /** The private feed and its files want Basic sign-in (US2): a 401 until the right one comes. */
    private fun challenge(request: RecordedRequest): MockResponse? {
        val path = request.url.encodedPath
        if (path != "/private.xml" && !path.startsWith("/private-audio/")) return null
        val expected = "Basic " + Base64.getEncoder().encodeToString("$USERNAME:$password".toByteArray())
        if (request.headers["Authorization"] == expected) return null
        return MockResponse
            .Builder()
            .code(401)
            .addHeader("WWW-Authenticate", "Basic realm=\"Members\"")
            .build()
    }

    private fun podcastAnswer(
        request: RecordedRequest,
        title: String,
        audio: String,
    ): MockResponse {
        if (unavailable && title == "Fake Mornings") return MockResponse.Builder().code(503).build()
        val etag = "\"" + episodes.sorted().joinToString("-") + "\""
        if (request.headers["If-None-Match"] == etag) return MockResponse.Builder().code(304).build()
        return MockResponse
            .Builder()
            .body(podcast(title, audio))
            .addHeader("Content-Type", "application/rss+xml")
            .addHeader("ETag", etag)
            .build()
    }

    private fun ok(
        body: String,
        type: String,
    ) = MockResponse
        .Builder()
        .body(body)
        .addHeader("Content-Type", type)
        .build()

    private fun isAudio(path: String) = path.startsWith("/audio/") || path.startsWith("/private-audio/")

    private fun picture() =
        MockResponse
            .Builder()
            .addHeader("Content-Type", "image/png")
            .body(Buffer().write(artwork))
            .build()

    /** A `Range: bytes=a-b` request gets 206 with that part; none gets the whole file. */
    private fun range(range: String?): MockResponse {
        val common = MockResponse.Builder().addHeader("Content-Type", "audio/wav").addHeader("Accept-Ranges", "bytes")
        if (range == null || !range.startsWith("bytes=")) return common.body(Buffer().write(wav)).build()
        val bounds = range.removePrefix("bytes=").split("-")
        val start = bounds.getOrNull(0)?.toIntOrNull() ?: 0
        val end = minOf(bounds.getOrNull(1)?.toIntOrNull() ?: (wav.size - 1), wav.size - 1)
        if (start >
            end
        ) {
            return MockResponse
                .Builder()
                .code(416)
                .addHeader("Content-Range", "bytes */${wav.size}")
                .build()
        }
        return common
            .code(206)
            .addHeader("Content-Range", "bytes $start-$end/${wav.size}")
            .body(Buffer().write(wav, start, end - start + 1))
            .build()
    }

    private fun podcast(
        title: String,
        audio: String,
    ): String {
        val days = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
        val items =
            episodes.filter { it in 1..31 }.sortedDescending().joinToString("\n") { n ->
                """<item><guid>fake-$n</guid><title>Episode $n</title>
                <pubDate>${days[(n - 1) % 7]}, ${"%02d".format(n)} Dec 2025 06:00:00 GMT</pubDate>
                <itunes:duration>60</itunes:duration><description>Notes for episode $n.</description>
                <enclosure url="$base/$audio/$n.wav" type="audio/wav" length="${wav.size}"/></item>"""
            }
        return """<?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd"><channel>
            <title>$title</title><link>$base/</link><itunes:author>MeTime tests</itunes:author>
            <description>A podcast for the UI tests.</description>
            $items
            </channel></rss>"""
    }

    private fun atomBlog(): String {
        val full =
            "<p>Full text of the <em>first</em> post.</p>" +
                "<script>document.body.innerHTML = '<p>$CANARY</p>'</script>" +
                "<p><a href=\"$base/plain/\">A link out</a></p>"
        return """<?xml version="1.0" encoding="utf-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom"><title>Fake Notes</title>
            <link rel="self" href="$base/atom.xml"/><link href="$base/"/><id>urn:fake:notes</id>
            <updated>2025-12-02T10:00:00Z</updated><author><name>MeTime tests</name></author>
            <entry><title>Full post</title><id>urn:fake:notes:2</id><link href="$base/posts/2"/>
            <updated>2025-12-02T10:00:00Z</updated><content type="html">${escaped(full)}</content></entry>
            <entry><title>Summary post</title><id>urn:fake:notes:1</id><link href="$base/posts/1"/>
            <updated>2025-12-01T10:00:00Z</updated><summary>Only the start of the second post.</summary></entry>
            </feed>"""
    }

    private fun escaped(text: String) = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    companion object {
        const val USERNAME = "ana"
        const val CANARY = "SCRIPT RAN"
        private const val SECONDS = 60
        private const val ARTWORK_PX = 64

        /** 8 kHz, 8-bit mono PCM silence in a WAV file. */
        fun silence(seconds: Int): ByteArray {
            val rate = 8_000
            val samples = rate * seconds
            val out = Buffer()
            out.writeUtf8("RIFF").writeIntLe(36 + samples).writeUtf8("WAVEfmt ")
            out
                .writeIntLe(16)
                .writeShortLe(1)
                .writeShortLe(1)
                .writeIntLe(rate)
                .writeIntLe(rate)
            out
                .writeShortLe(1)
                .writeShortLe(8)
                .writeUtf8("data")
                .writeIntLe(samples)
            out.write(ByteArray(samples) { 128.toByte() })
            return out.readByteArray()
        }
    }
}
