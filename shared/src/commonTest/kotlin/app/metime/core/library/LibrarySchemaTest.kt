package app.metime.core.library

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.fakes.TestPlatformServices
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** T013 (feature 001), T011 (feature 003): the fresh schema matches data-model.md exactly. */
class LibrarySchemaTest {
    private val platform = TestPlatformServices()
    private val core = AppCore(platform.services)

    @AfterTest
    fun tearDown() = core.close()

    private suspend fun driver(): SqlDriver {
        assertIs<StartupState.Ready>(core.start())
        return core.connection.driver
    }

    private fun SqlDriver.strings(
        sql: String,
        column: Int = 0,
    ): List<String> =
        executeQuery(null, sql, { cursor ->
            val out = mutableListOf<String>()
            while (cursor.next().value) out += cursor.getString(column).orEmpty()
            QueryResult.Value(out)
        }, 0).value

    private fun SqlDriver.columns(table: String): Map<String, ColumnInfo> =
        executeQuery(null, "PRAGMA table_info($table)", { cursor ->
            val out = mutableMapOf<String, ColumnInfo>()
            while (cursor.next().value) {
                out[cursor.getString(1)!!] =
                    ColumnInfo(
                        type = cursor.getString(2)!!,
                        notNull = cursor.getLong(3) == 1L,
                        default = cursor.getString(4),
                        primaryKey = cursor.getLong(5)!!.toInt(),
                    )
            }
            QueryResult.Value(out)
        }, 0).value

    private data class ColumnInfo(val type: String, val notNull: Boolean, val default: String?, val primaryKey: Int)

    @Test
    fun allTablesExist() =
        runTest {
            val tables = driver().strings("SELECT name FROM sqlite_master WHERE type = 'table' ORDER BY name").toSet()
            val expected =
                setOf(
                    "content_item",
                    "note",
                    "playlist",
                    "playlist_entry",
                    "engagement_event",
                    "setting",
                    "library_meta",
                    "details_lookup",
                    "feed_show",
                    "feed_episode",
                    "music_folder",
                    "music_album",
                    "music_track",
                )
            assertTrue(tables.containsAll(expected), "missing tables: ${expected - tables}")
        }

    @Test
    fun contentItemColumnsMatchDataModel() =
        runTest {
            val columns = driver().columns("content_item")
            assertEquals(
                listOf(
                    "id",
                    "kind",
                    "source",
                    "url",
                    "local_ref",
                    "title",
                    "thumbnail_url",
                    "duration_seconds",
                    "state",
                    "progress_seconds",
                    "availability",
                    "enrichment_status",
                    "metadata",
                    "saved_at",
                    "created_at",
                    "updated_at",
                    "deleted_at",
                    "identity_key",
                    "shared_text",
                    "shared_from_app",
                    "shared_from_basis",
                    "visibility",
                    "embeddable",
                ).toSet(),
                columns.keys,
            )
            assertEquals(1, columns.getValue("id").primaryKey)
            assertTrue(columns.getValue("url").notNull.not())
            assertTrue(columns.getValue("local_ref").notNull.not())
            assertTrue(columns.getValue("title").notNull)
            assertEquals("'unplayed'", columns.getValue("state").default)
            assertEquals("0", columns.getValue("progress_seconds").default)
            assertEquals("'available'", columns.getValue("availability").default)
            assertEquals("'pending'", columns.getValue("enrichment_status").default)
            assertEquals("'{}'", columns.getValue("metadata").default)
            listOf(
                "saved_at",
                "created_at",
                "updated_at",
                "deleted_at",
            ).forEach { assertEquals("INTEGER", columns.getValue(it).type) }
            listOf("deleted_at", "identity_key", "shared_text", "shared_from_app", "shared_from_basis")
                .forEach { assertTrue(columns.getValue(it).notNull.not(), "$it is optional") }
        }

    @Test
    fun contentItemIndexesMatchDataModel() =
        runTest {
            val driver = driver()
            val indexes =
                driver
                    .strings(
                        "SELECT name FROM sqlite_master WHERE type = 'index' AND tbl_name = 'content_item'",
                    ).toSet()
            assertTrue(
                indexes.containsAll(
                    setOf(
                        "content_item_saved_at",
                        "content_item_kind",
                        "content_item_source",
                        "content_item_state",
                        "content_item_identity_live",
                        "content_item_deleted_at",
                        "content_item_local_ref_unique",
                    ),
                ),
            )
            assertTrue("content_item_url_unique" !in indexes, "URLs aren't unique by themselves since v2")
            val identitySql =
                driver
                    .strings(
                        "SELECT sql FROM sqlite_master WHERE name = 'content_item_identity_live'",
                    ).single()
            assertTrue(
                identitySql.contains("UNIQUE") &&
                    identitySql.contains("deleted_at IS NULL") &&
                    identitySql.contains("identity_key IS NOT NULL"),
            )
            val localIndexSql =
                driver
                    .strings(
                        "SELECT sql FROM sqlite_master WHERE name = 'content_item_local_ref_unique'",
                    ).single()
            assertTrue(localIndexSql.contains("UNIQUE") && localIndexSql.contains("WHERE local_ref IS NOT NULL"))
        }

    @Test
    fun otherTablesMatchDataModel() =
        runTest {
            val driver = driver()
            assertEquals(setOf("id", "item_id", "body", "created_at", "updated_at"), driver.columns("note").keys)
            // Feature 006 data-model.md: playlist.deleted_at, playlist.resume_entry_id, playlist.play_from_start.
            val playlist = driver.columns("playlist")
            assertEquals(
                setOf(
                    "id",
                    "name",
                    "sort_index",
                    "created_at",
                    "updated_at",
                    "deleted_at",
                    "resume_entry_id",
                    "play_from_start",
                ),
                playlist.keys,
            )
            assertEquals("0", playlist.getValue("play_from_start").default)
            // Feature 006 data-model.md: playlist_entry.id, playlist_entry.item_id, playlist_entry.episode_id.
            val entry = driver.columns("playlist_entry")
            assertEquals(setOf("id", "playlist_id", "item_id", "episode_id", "position", "added_at"), entry.keys)
            assertEquals(1, entry.getValue("id").primaryKey)
            assertTrue(!entry.getValue("item_id").notNull && !entry.getValue("episode_id").notNull)
            assertEquals(setOf("key", "value", "updated_at"), driver.columns("setting").keys)

            val indexes = driver.strings("SELECT name FROM sqlite_master WHERE type = 'index'").toSet()
            assertTrue(
                indexes.containsAll(
                    setOf(
                        "note_item_created",
                        "engagement_event_item_occurred",
                        "engagement_event_occurred",
                        "engagement_event_episode",
                    ),
                ),
            )
            val entrySql = driver.strings("SELECT sql FROM sqlite_master WHERE name = 'playlist_entry'").single()
            assertTrue(entrySql.contains("UNIQUE (playlist_id, item_id)"))
            assertTrue(entrySql.contains("UNIQUE (playlist_id, episode_id)"))
            assertTrue(entrySql.contains("CHECK ((item_id IS NULL) <> (episode_id IS NULL))"))
            // Positions are kept dense by the core, not by a UNIQUE (research R1): moves shift ranges.
            assertTrue(!entrySql.contains("UNIQUE (playlist_id, position)"))
            assertTrue(
                indexes.containsAll(setOf("playlist_entry_position", "playlist_entry_item", "playlist_entry_episode")),
            )
            assertTrue("playlist_live_updated" in indexes)
        }

    @Test
    fun detailsLookupMatchesDataModel() =
        runTest {
            val driver = driver()
            val lookup = driver.columns("details_lookup")
            assertEquals(
                setOf("item_id", "purpose", "attempts", "next_attempt_at", "last_outcome", "created_at", "updated_at"),
                lookup.keys,
            )
            assertEquals(1, lookup.getValue("item_id").primaryKey)
            assertEquals(2, lookup.getValue("purpose").primaryKey)
            assertEquals("0", lookup.getValue("attempts").default)
            assertTrue(lookup.getValue("last_outcome").notNull.not())
            val onDelete = driver.strings("PRAGMA foreign_key_list(details_lookup)", column = 6)
            assertEquals(listOf("CASCADE"), onDelete)
            assertTrue(
                "details_lookup_next_attempt" in driver.strings("SELECT name FROM sqlite_master WHERE type = 'index'"),
            )
        }

    @Test
    fun foreignKeysCascadeAndAreEnforced() =
        runTest {
            val driver = driver()
            assertEquals("1", driver.strings("PRAGMA foreign_keys").single())
            listOf("note", "playlist_entry", "feed_show", "feed_episode").forEach { table ->
                val onDelete = driver.strings("PRAGMA foreign_key_list($table)", column = 6)
                assertTrue(onDelete.isNotEmpty() && onDelete.all { it == "CASCADE" }, "$table must cascade")
            }
            // Events cascade with their item; an episode's removal only clears episode_id (feature 005).
            val events =
                driver
                    .strings("PRAGMA foreign_key_list(engagement_event)", column = 2)
                    .zip(driver.strings("PRAGMA foreign_key_list(engagement_event)", column = 6))
                    .toMap()
            assertEquals(
                mapOf("content_item" to "CASCADE", "feed_episode" to "SET NULL", "music_track" to "SET NULL"),
                events,
            )
        }

    @Test
    fun engagementEventColumnsMatchDataModel() =
        runTest {
            val driver = driver()
            val event = driver.columns("engagement_event")
            assertEquals(
                setOf(
                    "id",
                    "item_id",
                    "type",
                    "occurred_at",
                    "duration_seconds",
                    "is_estimated",
                    "created_at",
                    "episode_id",
                    // Feature 007: the album track an event is about.
                    "track_id",
                ),
                event.keys,
            )
            assertEquals("0", event.getValue("is_estimated").default)
        }

    @Test
    fun schemaVersionIsSeven() =
        runTest {
            val driver = driver()
            assertEquals(7L, LibraryConnection.schemaVersion(driver))
        }
}
