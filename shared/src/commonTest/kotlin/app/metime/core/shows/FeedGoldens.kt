package app.metime.core.shows

import app.metime.core.fakes.testFileSystem
import app.metime.core.fakes.testResourcesDir
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import okio.ByteString.Companion.encodeUtf8

/**
 * Golden files for the recorded feeds (T007, SC-009): what the parser makes of each, as stable
 * JSON. Long HTML is kept as its length and SHA-256 so the files stay small while any change to
 * a byte still shows.
 */
object FeedGoldens {
    private const val INLINE_MAX = 200
    private val json = Json { prettyPrint = true }

    /** The real feeds and the address each was fetched from (`README.md`'s order isn't needed). */
    fun feeds(): List<String> =
        testFileSystem
            .list(testResourcesDir() / "feeds/real")
            .map { it.name }
            .filter { it.endsWith(".xml") }
            .sorted()

    fun render(name: String): String {
        val bytes =
            app.metime.core.fakes
                .testResource("feeds/real/$name")
        val result = FeedParser.read(bytes, "https://feeds.example/$name")
        val body =
            when (result) {
                is FeedParser.Result.Feed -> feed(result.feed)
                else -> JsonPrimitive(result.toString())
            }
        return json.encodeToString(JsonElement.serializer(), body) + "\n"
    }

    private fun feed(feed: ParsedFeed) =
        buildJsonObject {
            put("type", JsonPrimitive(feed.type.raw))
            put("title", text(feed.title))
            put("author", text(feed.author))
            put("description", text(feed.description))
            put("webUrl", text(feed.webUrl))
            put("artworkUrl", text(feed.artworkUrl))
            put("newFeedUrl", text(feed.newFeedUrl))
            put(
                "items",
                buildJsonArray {
                    feed.items.forEach { item ->
                        add(
                            buildJsonObject {
                                put("key", text(item.key))
                                put("title", text(item.title))
                                put("summary", text(item.summary))
                                put("content", text(item.content))
                                put("contentIsFull", JsonPrimitive(item.contentIsFull))
                                put("publishedAt", JsonPrimitive(item.publishedAt))
                                put("durationSeconds", JsonPrimitive(item.durationSeconds))
                                put("mediaUrl", text(item.mediaUrl))
                                put("mediaKind", JsonPrimitive(item.mediaKind?.raw))
                                put("mediaMime", text(item.mediaMime))
                                put("webUrl", text(item.webUrl))
                                put("artworkUrl", text(item.artworkUrl))
                            },
                        )
                    }
                },
            )
        }

    private fun text(value: String?): JsonElement =
        when {
            value == null -> JsonNull
            value.length <= INLINE_MAX -> JsonPrimitive(value)
            else -> JsonPrimitive("sha256:${value.encodeUtf8().sha256().hex()} length:${value.length}")
        }
}
