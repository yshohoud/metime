package app.metime.core.export

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.fakes.LibraryFixtures
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.library.model.ContentItem
import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.toRow
import com.networknt.schema.SchemaRegistry
import com.networknt.schema.SchemaRegistryConfig
import com.networknt.schema.SpecificationVersion
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.Path.Companion.toPath
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/** T087: every export validates against the published schema and matches the library (FR-020). */
class ExportSchemaContractTest {
    private val platform = TestPlatformServices()
    private val cores = mutableListOf<AppCore>()
    private val mapper = ObjectMapper()

    @AfterTest
    fun tearDown() = cores.forEach { it.close() }

    private suspend fun started(): AppCore =
        AppCore(platform.services).also {
            cores += it
            assertTrue(it.start() !is StartupState.MigrationFailed)
        }

    private suspend fun AppCore.exported(): JsonNode {
        val done = assertIs<ExportProgress.Completed>(export.export().last())
        val text = File(done.path).readText()
        val errors = schema.validate(mapper.readTree(text))
        assertTrue(errors.isEmpty(), "schema errors: $errors")
        return mapper.readTree(text)
    }

    @Test
    fun anEmptyLibraryExportsAValidFile() =
        runTest {
            val json = started().exported()
            assertEquals("metime-library-export", json["format"].asText())
            assertEquals(0, json["items"].size())
            assertFalse(json.path("salvage").asBoolean(false))
        }

    @Test
    fun theVersionOneFixtureExportsAValidFile() =
        runTest {
            val fixture = "src/commonTest/resources/fixtures/library-v1.db".toPath()
            FileSystem.SYSTEM.createDirectories(platform.locations.root)
            FileSystem.SYSTEM.copy(fixture, platform.locations.libraryDb)
            val core = started()
            val counts = core.libraryCounts()
            val json = core.exported()
            assertEquals(counts.items, json["items"].size())
            assertEquals(counts.playlists, json["playlists"].size())
            assertEquals(counts.engagementEvents, json["engagementEvents"].size())
        }

    @Test
    fun tenThousandItemsExportCompletelyAndInOrder() =
        runTest(timeout = 5.minutes) {
            val core = started()
            LibraryFixtures.populate(core.connection, items = 10_000, longTitles = false)
            core.settings.setCrashReports(false, null)
            val counts = core.libraryCounts()
            val json = core.exported()
            assertEquals(counts.items, json["items"].size())
            assertEquals(counts.notes, json["items"].sumOf { it["notes"].size() })
            assertEquals(counts.playlists, json["playlists"].size())
            assertEquals(counts.playlistEntries, json["playlists"].sumOf { it["itemIds"].size() })
            assertEquals(counts.engagementEvents, json["engagementEvents"].size())
            assertEquals(counts.settings, json["settings"].size())
            // Playlist order follows playlist_entry.position.
            val db = core.connection.database
            for (playlist in json["playlists"]) {
                val expected =
                    db.playlistQueries
                        .listItemIds(playlist["id"].asText())
                        .executeAsList()
                        .mapNotNull { it }
                // Jackson 3's JsonNode has its own map(); iterate it as a list of nodes.
                val ids: Iterable<JsonNode> = playlist["itemIds"]
                assertEquals(expected, ids.map { it.asString() })
            }
        }

    @Test
    fun unknownSettingKeysAreKept() =
        runTest {
            val core = started()
            core.connection.database.settingQueries
                .upsert("future.feature", """{"enabled":true,"level":3}""", 1L)
            val settings = core.exported()["settings"]
            assertEquals(3, settings["future.feature"]["level"].asInt())
        }

    @Test
    fun localFolderItemsCarryNoFileNameOrLocation() =
        runTest {
            val core = started()
            val item =
                ContentItem(
                    id = LibraryFixtures.id(1, 9),
                    kind = ItemKind.LocalMedia,
                    source = "local_folder",
                    url = null,
                    identityKey = null,
                    localRef = "content://com.android.externalstorage/tree/primary%3AMovies/secret-holiday.mp4",
                    title = "Holiday",
                    // T149: a local thumbnail reference must not leave either.
                    thumbnailUrl = "file:///storage/emulated/0/Movies/secret-holiday.jpg",
                    durationSeconds = 60,
                    savedAt = 1,
                    createdAt = 1,
                    updatedAt = 1,
                )
            core.connection.database.contentItemQueries
                .insert(item.toRow())
            val done = assertIs<ExportProgress.Completed>(core.export.export().last())
            val text = File(done.path).readText()
            assertTrue(schema.validate(mapper.readTree(text)).isEmpty())
            for (secret in listOf(
                "secret-holiday",
                "externalstorage",
                "content://",
                "file://",
                "local_ref",
                "localRef",
            )) {
                assertFalse(text.contains(secret), "\"$secret\" is in the export")
            }
            assertEquals("Holiday", mapper.readTree(text)["items"][0]["title"].asText())
        }

    /**
     * T093 (FR-036, feature 003 data-model.md Export): deleted items leave `items` and appear only as
     * history, with nothing that identifies them; live items carry what came with the share.
     */
    @Test
    fun deletedItemsAreExportedOnlyAsHistory() =
        runTest {
            val core = started()
            val kept =
                assertIs<app.metime.core.capture.CaptureOutcome.Saved>(
                    core.capture.capture(
                        app.metime.core.capture.SharePayload(
                            text = "Kept text https://example.com/kept",
                            reportedApp = "com.android.chrome",
                        ),
                    ),
                ).itemId
            val gone =
                assertIs<app.metime.core.capture.CaptureOutcome.Saved>(
                    core.capture.capture(
                        app.metime.core.capture
                            .SharePayload(text = "Secret text https://example.com/secret-link"),
                    ),
                ).itemId
            core.connection.database.noteQueries
                .insert(LibraryFixtures.note(1, gone).toRow())
            core.items.delete(gone)

            val json = core.exported()
            val items = json["items"].toList()
            assertEquals(listOf(kept), items.map { it["id"].asString() })
            val live = items.single()
            assertEquals("Kept text", live["sharedText"].asString())
            assertEquals("chrome", live["sharedFromApp"].asString())
            assertEquals("reported", live["sharedFromBasis"].asString())

            val history = json["deletedItemHistory"].toList().single()
            assertEquals(gone, history["id"].asString())
            assertEquals("web", history["source"].asString())
            assertTrue(history.has("deletedAt") && history.has("kind") && history.has("durationSeconds"))
            assertEquals(listOf("saved"), history["events"].toList().map { it["type"].asString() })
            val names = history.propertyNames().toSet()
            assertEquals(setOf("id", "kind", "source", "durationSeconds", "deletedAt", "events"), names)
            val text = json.toString()
            assertFalse("secret-link" in text || "Secret text" in text || "Note 1" in text, "nothing identifying")
            assertTrue(json["engagementEvents"].toList().none { it["itemId"].asString() == gone })
        }

    /**
     * Feature 006 (T058, data-model.md "Export (additive)"): each playlist carries its entries in
     * order, Library items and episodes; itemIds keeps the Library items; deleted playlists are left out.
     */
    @Test
    fun playlistsExportTheirEntriesInOrder() =
        runTest {
            val support =
                app.metime.core.playlists
                    .PlaylistTestSupport()
                    .start()
            val core = support.core.also { cores += it }
            val video = support.item(1)
            val (_, episodes) = support.show(2, episodes = 1)
            val article = support.item(3)
            val kept =
                (
                    core.playlists.create(
                        "Commute",
                    ) as app.metime.core.playlists.PlaylistCreateResult.Created
                ).playlistId
            val gone =
                (
                    core.playlists.create(
                        "Gone",
                    ) as app.metime.core.playlists.PlaylistCreateResult.Created
                ).playlistId
            listOf(
                app.metime.core.playlists.PlaylistTarget
                    .Item(video),
                app.metime.core.playlists.PlaylistTarget
                    .Episode(episodes[0]),
                app.metime.core.playlists.PlaylistTarget
                    .Item(article),
            ).forEach { core.playlists.add(kept, it) }
            core.playlists.delete(gone)

            val playlists = core.exported()["playlists"].toList()
            assertEquals(listOf(kept), playlists.map { it["id"].asString() })
            val entries = playlists.single()["entries"].toList()
            assertEquals(
                listOf("itemId" to video, "episodeId" to episodes[0], "itemId" to article),
                entries.map { entry -> entry.propertyNames().single().let { it to entry[it].asString() } },
            )
            assertEquals(listOf(video, article), playlists.single()["itemIds"].toList().map { it.asString() })
        }

    /** T101: the example in docs/export-format.md stays a valid export. */
    @Test
    fun theDocumentedExampleIsValid() {
        val doc = File("../docs/export-format.md").readText()
        val example = Regex("```json\\n(.*?)```", RegexOption.DOT_MATCHES_ALL).find(doc)!!.groupValues[1]
        val errors = schema.validate(mapper.readTree(example))
        assertTrue(errors.isEmpty(), "docs/export-format.md example: $errors")
    }

    private companion object {
        val schema =
            SchemaRegistry
                .withDefaultDialect(SpecificationVersion.DRAFT_2020_12) { registry ->
                    registry.schemaRegistryConfig(SchemaRegistryConfig.builder().formatAssertionsEnabled(true).build())
                }.getSchema(File("../specs/001-app-core-settings/contracts/library-export.schema.json").inputStream())
    }
}
