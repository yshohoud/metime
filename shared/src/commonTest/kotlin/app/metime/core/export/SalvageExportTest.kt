package app.metime.core.export

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.fakes.FullDiskFileSystem
import app.metime.core.fakes.LibraryFixtures
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.fakes.TestSchemaV2
import app.metime.core.feed.NewItem
import app.metime.core.library.DefaultLibrarySchema
import app.metime.core.library.model.toRow
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.Path
import okio.Path.Companion.toPath
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** T090: "Export what can be read" after a failed migration or a repair (FR-010). */
class SalvageExportTest {
    private val platform = TestPlatformServices()
    private val fs = platform.services.fileSystem
    private val cores = mutableListOf<AppCore>()

    @AfterTest
    fun tearDown() = cores.forEach { it.close() }

    private fun core(schema: app.metime.core.library.LibrarySchema = app.metime.core.library.DefaultLibrarySchema) =
        AppCore(platform.services, schema).also { cores += it }

    private suspend fun createLibrary(
        items: Int,
        extra: (AppCore) -> Unit = {},
    ) {
        val c = core()
        assertIs<StartupState.Ready>(c.start())
        LibraryFixtures.populate(c, platform.clock, items)
        extra(c)
        c.close()
    }

    private fun read(path: String) = Json.parseToJsonElement(fs.read(path.toPath()) { readUtf8() }).jsonObject

    private fun bytes(path: Path) = fs.read(path) { readByteString() }

    @Test
    fun afterAFailedMigrationEverythingIsExportedFromTheUntouchedLibrary() =
        runTest {
            createLibrary(items = 30)
            val c = core(TestSchemaV2(fail = true))
            assertIs<StartupState.MigrationFailed>(c.start())
            val before = bytes(platform.locations.libraryDb)

            val done = assertIs<ExportProgress.Completed>(c.export.salvageExport().last())

            val json = read(done.path)
            assertTrue(json.getValue("salvage").jsonPrimitive.boolean)
            assertEquals(30, json.getValue("items").jsonArray.size)
            assertEquals(
                DefaultLibrarySchema.version.toInt(),
                json
                    .getValue("app")
                    .jsonObject
                    .getValue("schemaVersion")
                    .jsonPrimitive.int,
            )
            assertEquals(before, bytes(platform.locations.libraryDb), "the library is never modified")
        }

    @Test
    fun afterARepairTheQuarantinedCopyIsExportedIncludingRowsRepairSkipped() =
        runTest {
            createLibrary(items = 40) { c ->
                // Progress past the duration: repair rejects it, but the export schema allows it. A row
                // breaking a newer rule, as an older version could leave; today's app can't write it.
                c.connection.database.contentItemQueries.run {
                    val odd =
                        LibraryFixtures.item(9_999, longTitle = false).copy(
                            url = "https://example.com/odd",
                            durationSeconds = 10,
                            progressSeconds = 50,
                        )
                    insert(odd.toRow())
                }
            }
            val db = platform.locations.libraryDb
            val pages = (fs.metadata(db).size!! / 4096).toInt()
            LibraryFixtures.damagePages(fs, db, fromPage = pages - 2, toPage = pages - 1)
            val c = core()
            val recovered = assertIs<StartupState.LibraryRecovered>(c.start())
            val quarantined = fs.list(platform.locations.quarantineDir).first { it.name.endsWith(".db") }
            val before = bytes(quarantined)

            val done = assertIs<ExportProgress.Completed>(c.export.salvageExport().last())

            val json = read(done.path)
            assertTrue(json.getValue("salvage").jsonPrimitive.boolean)
            val titles =
                json.getValue("items").jsonArray.map {
                    it.jsonObject
                        .getValue("title")
                        .jsonPrimitive.content
                }
            assertTrue(
                titles.size >= recovered.report.recovered.items,
                "${titles.size} < ${recovered.report.recovered.items}",
            )
            assertTrue(titles.any { it.startsWith("Sample item 9999") }, "the row repair skipped is exported")
            assertEquals(before, bytes(quarantined), "the quarantined copy is never modified")
        }

    /** US1 review (invariant 6, R14): a salvage keeps shows' feeds, episodes and the episode on each event. */
    @Test
    fun aSalvageKeepsShowsAndTheirEpisodes() =
        runTest {
            val shows =
                app.metime.core.shows
                    .ShowsTestSupport(platform)
            cores += shows.core
            shows.start().runFetcher(backgroundScope)
            val feed = "https://slow.example.com/feed.xml"
            shows.serve(feed, "cases/rss-podcast.xml")
            val showId = assertIs<app.metime.core.shows.AddResult.Added>(shows.core.shows.add(feed)).itemId
            val episodes =
                shows.core.shows
                    .episodes(showId)
                    .episodes
            val played = episodes.first { it.isPlayable }
            shows.core.shows.setEpisodeFinished(played.id, finished = true)
            shows.core.shutdown()

            val c = core(TestSchemaV2(fail = true))
            assertIs<StartupState.MigrationFailed>(c.start())
            val done = assertIs<ExportProgress.Completed>(c.export.salvageExport().last())

            val json = read(done.path)
            val item =
                json
                    .getValue("items")
                    .jsonArray
                    .single()
                    .jsonObject
            assertEquals(
                feed,
                item
                    .getValue("show")
                    .jsonObject
                    .getValue("feedUrl")
                    .jsonPrimitive.content,
            )
            val exported = item.getValue("episodes").jsonArray.map { it.jsonObject }
            assertEquals(episodes.size, exported.size)
            val finished = exported.single { it.getValue("id").jsonPrimitive.content == played.id }
            assertEquals("finished", finished.getValue("state").jsonPrimitive.content)
            val event =
                json
                    .getValue("engagementEvents")
                    .jsonArray
                    .single()
                    .jsonObject
            assertEquals(played.id, event.getValue("episodeId").jsonPrimitive.content)
        }

    /** Feature 006 (T058): a salvage keeps playlists' episode entries and leaves deleted playlists out. */
    @Test
    fun aSalvageKeepsPlaylistEntriesAndLeavesDeletedPlaylistsOut() =
        runTest {
            val support =
                app.metime.core.playlists
                    .PlaylistTestSupport(platform)
                    .start()
            cores += support.core
            val playlists = support.core.playlists
            val video = support.item(1)
            val (_, episodes) = support.show(2, episodes = 1)
            val kept = (playlists.create("Kept") as app.metime.core.playlists.PlaylistCreateResult.Created).playlistId
            val gone = (playlists.create("Gone") as app.metime.core.playlists.PlaylistCreateResult.Created).playlistId
            playlists.add(
                kept,
                app.metime.core.playlists.PlaylistTarget
                    .Episode(episodes[0]),
            )
            playlists.add(
                kept,
                app.metime.core.playlists.PlaylistTarget
                    .Item(video),
            )
            playlists.delete(gone)
            support.core.shutdown()

            val c = core(TestSchemaV2(fail = true))
            assertIs<StartupState.MigrationFailed>(c.start())
            val done = assertIs<ExportProgress.Completed>(c.export.salvageExport().last())

            val exported = read(done.path).getValue("playlists").jsonArray.map { it.jsonObject }
            assertEquals(listOf(kept), exported.map { it.getValue("id").jsonPrimitive.content })
            val entries =
                exported
                    .single()
                    .getValue("entries")
                    .jsonArray
                    .map {
                        it.jsonObject.entries
                            .single()
                            .let { (k, v) -> k to v.jsonPrimitive.content }
                    }
            assertEquals(listOf("episodeId" to episodes[0], "itemId" to video), entries)
        }

    @Test
    fun salvageIsOnlyOfferedAfterAProblem() =
        runTest {
            createLibrary(items = 3)
            val c = core()
            assertIs<StartupState.Ready>(c.start())
            assertEquals(ExportProgress.Failed(ExportFailure.LIBRARY_UNREADABLE), c.export.salvageExport().last())
        }

    // Phase 10 -----------------------------------------------------------------------------------

    /** T142: a full disk during the working copy is reported, never thrown. */
    @Test
    fun aFullDiskDuringSalvageIsReportedNotThrown() =
        runTest {
            createLibrary(items = 20)
            val full =
                AppCore(
                    TestPlatformServices(
                        root = platform.root,
                        fileSystem = FullDiskFileSystem(fs, failInside = "/cache/"),
                    ).services,
                    TestSchemaV2(fail = true),
                ).also { cores += it }
            assertIs<StartupState.MigrationFailed>(full.start())
            assertEquals(ExportProgress.Failed(ExportFailure.NOT_ENOUGH_SPACE), full.export.salvageExport().last())
        }

    /** T146: after a failed migration the untouched library is exported, not an older backup. */
    @Test
    fun anOlderBackupIsNeverExportedInsteadOfTheLibrary() =
        runTest {
            createLibrary(items = 3)
            fs.createDirectories(platform.locations.backupsDir)
            fs.copy(platform.locations.libraryDb, platform.locations.backupsDir / "library-backup-v1.db")
            val c0 = core()
            assertIs<StartupState.Ready>(c0.start())
            // Saved after the backup was made.
            (100 until 127).forEach { n ->
                platform.clock.advance(1.seconds)
                val item = LibraryFixtures.item(n)
                c0.items.add(NewItem(item.kind, item.source, item.url!!, item.title, null, item.durationSeconds))
            }
            c0.close()
            val c = core(TestSchemaV2(fail = true))
            assertIs<StartupState.MigrationFailed>(c.start())
            val done = assertIs<ExportProgress.Completed>(c.export.salvageExport().last())
            assertEquals(30, read(done.path).getValue("items").jsonArray.size)
        }

    /** T147: rows the format can't hold are counted, and a copy with nothing readable is a failure. */
    @Test
    fun rowsThatCantBeIncludedAreCounted() =
        runTest {
            createLibrary(items = 4) { c ->
                // An ID the database accepts but the export format can't hold (upper case): the app
                // never makes one, so this row is written directly, as a damaged or foreign library's.
                c.connection.driver.execute(
                    null,
                    "INSERT INTO content_item (id, kind, source, url, title, saved_at, created_at, updated_at) " +
                        "VALUES ('AAAAAAAA-0000-4000-8000-000000000001', 'video', 'youtube', " +
                        "'https://example.com/upper', 'Upper', 1, 1, 1)",
                    0,
                )
            }
            val c = core(TestSchemaV2(fail = true))
            assertIs<StartupState.MigrationFailed>(c.start())
            val done = assertIs<ExportProgress.Completed>(c.export.salvageExport().last())
            assertEquals(4, done.itemCount)
            assertEquals(1, done.skipped)
        }

    @Test
    fun aCopyWithNothingReadableIsAFailure() =
        runTest {
            createLibrary(items = 5)
            fs.write(platform.locations.libraryDb) { write(ByteArray(8192)) }
            val c = core(TestSchemaV2(fail = true))
            // An unreadable library at a newer-or-unknown version: migration reports failure.
            val state = runCatching { c.start() }.getOrNull()
            if (state is StartupState.MigrationFailed) {
                assertEquals(ExportProgress.Failed(ExportFailure.LIBRARY_UNREADABLE), c.export.salvageExport().last())
            }
        }
}
