package app.metime.core.export

import app.metime.core.feed.NewItem
import app.metime.core.library.model.ItemKind
import app.metime.core.shows.AddResult
import app.metime.core.shows.ShowsTestSupport
import com.networknt.schema.SchemaRegistry
import com.networknt.schema.SchemaRegistryConfig
import com.networknt.schema.SpecificationVersion
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.test.runTest
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** T026 (research R14): shows and their episodes in the export; credentials and post bodies never. */
class ShowExportTest {
    private val t = ShowsTestSupport()
    private val mapper = ObjectMapper()

    @AfterTest
    fun tearDown() = t.close()

    private suspend fun exported(): Pair<JsonNode, String> {
        val done =
            assertIs<ExportProgress.Completed>(
                t.core.export
                    .export()
                    .last(),
            )
        val text = File(done.path).readText()
        val errors = schema.validate(mapper.readTree(text))
        assertTrue(errors.isEmpty(), "schema errors: $errors")
        return mapper.readTree(text) to text
    }

    private suspend fun add(
        address: String,
        served: String,
    ): String {
        t.serve(served, "cases/rss-podcast.xml")
        return assertIs<AddResult.Added>(t.core.shows.add(address)).itemId
    }

    @Test
    fun aShowExportsItsFeedAndEpisodesButNoBodiesOrCredentials() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val id = add("https://me:secret-pw@slow.example.com/feed.xml", served = "https://slow.example.com/feed.xml")
            val episodeId =
                t.core.shows
                    .episodes(id)
                    .episodes
                    .first { it.isPlayable }
                    .id
            t.core.shows.setEpisodeFinished(episodeId, finished = true)
            t.core.items.add(NewItem(ItemKind.Article, "web", "https://example.com/a", "A", null, null))

            val (json, text) = exported()
            val item = json["items"].single { it["id"].asText() == id }
            assertEquals("show", item["kind"].asText())
            val show = item["show"]
            assertEquals("https://slow.example.com/feed.xml", show["feedUrl"].asText())
            assertEquals("podcast", show["type"].asText())
            assertFalse(show["feedAddressMayBePrivate"].asBoolean())
            val episodes = item["episodes"]
            assertTrue(episodes.size() >= 4)
            val finished = episodes.single { it["id"].asText() == episodeId }
            assertEquals("finished", finished["state"].asText())
            assertTrue(finished["finished"].asBoolean())
            assertTrue(finished.has("mediaUrl") && finished.has("inFeed") && finished.has("key"))
            assertFalse(finished.has("content"), "post bodies aren't exported")
            assertEquals(episodeId, json["engagementEvents"].single()["episodeId"].asText())

            assertFalse("secret-pw" in text, "credentials are never exported")
            assertFalse("<p>" in text, "no post bodies")
            val article = json["items"].single { it["kind"].asText() == "article" }
            assertFalse(article.has("show") || article.has("episodes"), "only shows carry them")
        }

    @Test
    fun aShowWhoseAddressHasAKeySaysItMayBePrivate() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val address = "https://feeds.example.com/members.xml?api_key=abc123"
            val id = add(address, served = address)
            val show = exported().first["items"].single { it["id"].asText() == id }["show"]
            assertEquals(address, show["feedUrl"].asText(), "kept as given: the user decides what to share")
            assertTrue(show["feedAddressMayBePrivate"].asBoolean())
        }

    @Test
    fun anAddressThatLooksPrivateSaysSo() {
        val private =
            listOf(
                "https://example.com/feed?token=abc",
                "https://example.com/feed.xml?Key=1",
                "https://example.com/p/a8F3kQ9zLm2Xv7Rt1Yc5Wn0B/feed",
                "https://example.com/feed?auth=x&sig=y",
                "https://example.com/feed?auth_token=x",
                "https://example.com/feed?private_key=x",
                "https://example.substack.com/private/1f2e3d4c-aaaa-bbbb-cccc-0123456789ab.rss",
                "https://feeds.example.com/p/0a1b2c3d4e5f60718293a4b5c6d7e8f9/feed.xml",
                "https://media.example.com/a8F3kQ9zLm2Xv7Rt1Yc5Wn0B.mp3",
            )
        val public =
            listOf(
                "https://example.com/feed.xml",
                "https://example.com/podcasts/the-daily-show-with-a-long-name/feed",
                "https://example.com/feed?page=2",
                "https://example.com/podcasts/the-daily-show-2024-episodes/feed.xml",
                "https://feeds.example.com/rss/2024/12/05/episodes.xml",
                "https://example.com/feed?monkey=1",
            )
        private.forEach { assertTrue(ExportShows.feedAddressMayBePrivate(it), it) }
        public.forEach { assertFalse(ExportShows.feedAddressMayBePrivate(it), it) }
    }

    private companion object {
        val schema =
            SchemaRegistry
                .withDefaultDialect(SpecificationVersion.DRAFT_2020_12) { registry ->
                    registry.schemaRegistryConfig(SchemaRegistryConfig.builder().formatAssertionsEnabled(true).build())
                }.getSchema(File("../specs/001-app-core-settings/contracts/library-export.schema.json").inputStream())
    }
}
