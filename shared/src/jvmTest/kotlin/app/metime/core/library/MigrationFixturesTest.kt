package app.metime.core.library

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.fakes.LibraryFixtures
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.platform.JvmDatabaseDriverFactory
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

    /** Every row of every user table, as text, keyed by table. */
    private fun snapshot(driver: SqlDriver): Map<String, List<String>> =
        TABLES.associateWith { table ->
            driver
                .executeQuery(null, "SELECT * FROM $table ORDER BY rowid", { cursor ->
                    val rows = mutableListOf<String>()
                    while (cursor.next().value) {
                        rows += (0 until COLUMNS.getValue(table)).joinToString("|") { cursor.getString(it) ?: "∅" }
                    }
                    QueryResult.Value(rows)
                }, 0)
                .value
        }

    private fun snapshotOf(file: Path): Map<String, List<String>> {
        val driver = JvmDatabaseDriverFactory().open(file)
        return try {
            snapshot(driver)
        } finally {
            driver.close()
        }
    }

    private suspend fun migrated(fixture: Path): Pair<Map<String, List<String>>, Map<String, List<String>>> {
        val before = snapshotOf(fixture)
        val platform = TestPlatformServices()
        FileSystem.SYSTEM.createDirectories(platform.locations.root)
        FileSystem.SYSTEM.copy(fixture, platform.locations.libraryDb)
        val core = AppCore(platform.services).also { cores += it }
        assertIs<StartupState.Ready>(core.start(), "${fixture.name} opens")
        return before to snapshot(core.connection.driver)
    }

    @Test
    fun everyCommittedFixtureMigratesWithEveryRowIntact() =
        runTest {
            val files = FileSystem.SYSTEM.list(fixtures).filter { it.name.matches(Regex("""library-v\d+\.db""")) }
            assertTrue(files.isNotEmpty(), "no fixtures found")
            for (fixture in files) {
                val (before, after) = migrated(fixture)
                for (table in TABLES) {
                    assertEquals(before.getValue(table), after.getValue(table), "${fixture.name}: $table changed")
                }
            }
        }

    @Test
    fun aTenThousandItemLibraryMigratesWithEveryRowIntact() =
        runTest(timeout = 5.minutes) {
            // Built at the oldest released version: today that's the current one, so this checks the
            // open path end to end; when v2 ships, build this at v1 with the v1 fixture schema.
            val source = TestPlatformServices()
            val builder = AppCore(source.services).also { cores += it }
            assertIs<StartupState.Ready>(builder.start())
            LibraryFixtures.populate(builder.connection, items = 10_000, longTitles = false)
            builder.close()
            val (before, after) = migrated(source.locations.libraryDb)
            assertEquals(10_000, after.getValue("content_item").size)
            for (table in TABLES) assertEquals(before.getValue(table), after.getValue(table), table)
        }

    private companion object {
        val COLUMNS =
            mapOf(
                "content_item" to 16,
                "note" to 5,
                "playlist" to 5,
                "playlist_entry" to 4,
                "engagement_event" to 7,
                "setting" to 3,
            )
        val TABLES = COLUMNS.keys.toList()
    }
}
