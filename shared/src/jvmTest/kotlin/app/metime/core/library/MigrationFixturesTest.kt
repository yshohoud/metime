package app.metime.core.library

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.fakes.LibraryFixtures
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.library.model.Validation
import app.metime.core.platform.JvmDatabaseDriverFactory
import app.metime.db.LibraryDatabase
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * T102, SC-005: every committed fixture (one per released schema version) migrates to the current
 * version with every row and value intact. Each release that changes the schema adds a fixture
 * (CLAUDE.md), and this test picks it up automatically.
 */
class MigrationFixturesTest {
    private val fixtures = "src/commonTest/resources/fixtures".toPath()
    private val cores = mutableListOf<AppCore>()

    @AfterTest
    fun tearDown() = cores.forEach { it.close() }

    /**
     * Every row of every user table, as text, keyed by table: [columns] lists, per table, the
     * columns to read (those the fixture has; a migration may add more after them).
     */
    private fun snapshot(
        driver: SqlDriver,
        columns: Map<String, List<String>>,
    ): Map<String, List<String>> =
        columns.keys.associateWith { table ->
            val names = columns.getValue(table)
            driver
                .executeQuery(null, "SELECT ${names.joinToString()} FROM $table ORDER BY rowid", { cursor ->
                    val rows = mutableListOf<String>()
                    while (cursor.next().value) {
                        rows += names.indices.joinToString("|") { cursor.getString(it) ?: "∅" }
                    }
                    QueryResult.Value(rows)
                }, 0)
                .value
        }

    /** Every table the fixture has, except the version bookkeeping (which changes on purpose). */
    private fun tablesOf(driver: SqlDriver): List<String> =
        driver
            .executeQuery(null, "SELECT name FROM sqlite_master WHERE type = 'table' ORDER BY name", { cursor ->
                val names = mutableListOf<String>()
                while (cursor.next().value) names += cursor.getString(0)!!
                QueryResult.Value(names)
            }, 0)
            .value
            .filter { it != "library_meta" && !it.startsWith("sqlite_") }

    private fun columnsOf(driver: SqlDriver): Map<String, List<String>> =
        tablesOf(driver).associateWith { table ->
            driver
                .executeQuery(null, "PRAGMA table_info($table)", { cursor ->
                    val names = mutableListOf<String>()
                    while (cursor.next().value) names += cursor.getString(1)!!
                    QueryResult.Value(names)
                }, 0)
                .value
        }

    private class Migrated(
        val before: Map<String, List<String>>,
        val after: Map<String, List<String>>,
        val core: AppCore,
    )

    private suspend fun migrated(fixture: Path): Migrated {
        // Read from a copy: a committed fixture is never opened read-write (CLEANUP, feature 005 T006).
        val copy = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "metime-migrate-${System.nanoTime()}" / fixture.name
        FileSystem.SYSTEM.createDirectories(copy.parent!!)
        FileSystem.SYSTEM.copy(fixture, copy)
        val driver = JvmDatabaseDriverFactory().open(copy)
        val columns = columnsOf(driver)
        val before =
            try {
                snapshot(driver, columns)
            } finally {
                driver.close()
            }
        val platform = TestPlatformServices()
        FileSystem.SYSTEM.createDirectories(platform.locations.root)
        FileSystem.SYSTEM.copy(fixture, platform.locations.libraryDb)
        val core = AppCore(platform.services).also { cores += it }
        assertIs<StartupState.Ready>(core.start(), "${fixture.name} opens")
        return Migrated(before, snapshot(core.connection.driver, columns), core)
    }

    private fun SqlDriver.strings(sql: String): List<String?> =
        executeQuery(null, sql, { cursor ->
            val out = mutableListOf<String?>()
            while (cursor.next().value) out += cursor.getString(0)
            QueryResult.Value(out)
        }, 0).value

    @Test
    fun everyCommittedFixtureMigratesWithEveryRowIntact() =
        runTest {
            val files = FileSystem.SYSTEM.list(fixtures).filter { it.name.matches(Regex("""library-v\d+\.db""")) }
            assertTrue(files.isNotEmpty(), "no fixtures found")
            for (fixture in files) {
                val result = migrated(fixture)
                assertTrue("content_item" in result.before, "${fixture.name} has tables")
                for (table in result.before.keys) {
                    assertEquals(
                        result.before.getValue(table),
                        result.after.getValue(table),
                        "${fixture.name}: $table changed",
                    )
                }
            }
        }

    /** T007 (feature 003, research.md R9): what the v1 -> v2 migration adds. */
    @Test
    fun versionOneGainsSharingColumnsAndLookupsWithoutChangingAnything() =
        runTest {
            val driver = migrated(fixtures / "library-v1.db").core.connection.driver
            val keysMatchUrls =
                driver.strings("SELECT count(*) FROM content_item WHERE identity_key IS url").single()
            val items = driver.strings("SELECT count(*) FROM content_item").single()
            assertEquals(items, keysMatchUrls, "identity_key starts as the item's URL")
            for (column in listOf("deleted_at", "shared_text", "shared_from_app", "shared_from_basis")) {
                assertEquals(
                    "0",
                    driver.strings("SELECT count(*) FROM content_item WHERE $column IS NOT NULL").single(),
                    "$column starts empty",
                )
            }
            val indexes = driver.strings("SELECT name FROM sqlite_master WHERE type = 'index'")
            assertTrue("content_item_identity_live" in indexes)
            assertTrue("content_item_deleted_at" in indexes)
            assertTrue("content_item_url_unique" !in indexes)
            assertEquals("0", driver.strings("SELECT count(*) FROM details_lookup").single())
            assertEquals(
                listOf(DefaultLibrarySchema.version.toString()),
                driver.strings("SELECT value FROM library_meta WHERE key = 'schema_version'"),
            )
        }

    /** Feature 005 T006 (data-model.md "Migration 2 → 3"): older libraries gain empty show tables. */
    @Test
    fun olderVersionsGainEmptyShowTablesAndNoEpisodeOnTheirEvents() =
        runTest {
            for (name in listOf("library-v1.db", "library-v2.db")) {
                val driver = migrated(fixtures / name).core.connection.driver
                assertEquals("0", driver.strings("SELECT count(*) FROM feed_show").single(), name)
                assertEquals("0", driver.strings("SELECT count(*) FROM feed_episode").single(), name)
                assertEquals(
                    "0",
                    driver.strings("SELECT count(*) FROM engagement_event WHERE episode_id IS NOT NULL").single(),
                    name,
                )
                assertTrue(
                    driver.strings("SELECT count(*) FROM engagement_event").single()!!.toInt() > 0,
                    "$name keeps its history",
                )
                // Items saved from feeds by feature 003 stay links.
                assertEquals("0", driver.strings("SELECT count(*) FROM content_item WHERE kind = 'show'").single())
            }
        }

    /**
     * Feature 006 T003 (data-model.md "Migration 3 → 4"): every entry gains its own id
     * (playlist_entry.id) and no episode (playlist_entry.episode_id); playlists start live with no
     * resume place (playlist.deleted_at, playlist.resume_entry_id, playlist.play_from_start).
     */
    @Test
    fun olderVersionsGainEntryIdsAndLivePlaylists() =
        runTest {
            for (name in listOf("library-v1.db", "library-v2.db", "library-v3.db")) {
                val driver = migrated(fixtures / name).core.connection.driver
                val ids = driver.strings("SELECT id FROM playlist_entry")
                assertTrue(ids.isNotEmpty(), "$name has playlist entries")
                assertTrue(ids.all { it != null && Validation.isId(it) }, "$name: every entry has a UUID")
                assertEquals(ids.size, ids.toSet().size, "$name: entry ids are unique")
                assertEquals(
                    "0",
                    driver.strings("SELECT count(*) FROM playlist_entry WHERE episode_id IS NOT NULL").single(),
                    name,
                )
                assertEquals(
                    "0",
                    driver
                        .strings(
                            "SELECT count(*) FROM playlist WHERE deleted_at IS NOT NULL OR " +
                                "resume_entry_id IS NOT NULL OR play_from_start <> 0",
                        ).single(),
                    name,
                )
            }
        }

    /** Feature 007 T010 (data-model.md "Migration 5 → 6"): older libraries gain empty music tables. */
    @Test
    fun olderVersionsGainEmptyMusicTablesAndNoTrackOnTheirEvents() =
        runTest {
            for (version in 1..5) {
                val name = "library-v$version.db"
                val driver = migrated(fixtures / name).core.connection.driver
                for (table in listOf("music_folder", "music_album", "music_track")) {
                    assertEquals("0", driver.strings("SELECT count(*) FROM $table").single(), "$name: $table")
                }
                assertEquals(
                    "0",
                    driver.strings("SELECT count(*) FROM engagement_event WHERE track_id IS NOT NULL").single(),
                    name,
                )
                assertEquals("0", driver.strings("SELECT count(*) FROM content_item WHERE kind = 'album'").single())
            }
        }

    @Test
    fun aTenThousandItemLibraryMigratesWithEveryRowIntact() =
        runTest(timeout = 5.minutes) {
            // Built at the oldest released version (v1): the v1 fixture's empty schema, filled with
            // 10,000 items through plain SQL so the rows have only v1's columns.
            val source = TestPlatformServices()
            FileSystem.SYSTEM.createDirectories(source.locations.root)
            FileSystem.SYSTEM.copy(fixtures / "library-v1.db", source.locations.libraryDb)
            val driver = JvmDatabaseDriverFactory().open(source.locations.libraryDb)
            try {
                driver.execute(null, "DELETE FROM content_item", 0)
                LibraryDatabase(driver).transaction {
                    for (n in 1..10_000) {
                        val item = LibraryFixtures.item(n, longTitle = false)
                        driver.execute(
                            null,
                            "INSERT INTO content_item (id, kind, source, url, title, saved_at, created_at, " +
                                "updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                            8,
                        ) {
                            bindString(0, item.id)
                            bindString(1, item.kind.raw)
                            bindString(2, item.source)
                            bindString(3, item.url)
                            bindString(4, item.title)
                            bindLong(5, item.savedAt)
                            bindLong(6, item.createdAt)
                            bindLong(7, item.updatedAt)
                        }
                    }
                }
            } finally {
                driver.close()
            }
            val result = migrated(source.locations.libraryDb)
            assertEquals(10_000, result.after.getValue("content_item").size)
            for (table in result.before.keys) {
                assertEquals(result.before.getValue(table), result.after.getValue(table), table)
            }
        }
}
