package app.metime.core.music

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.fakes.TestPlatformServices
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Feature 007 T005 (data-model.md): the music tables, their keys and what deleting cascades to. */
class MusicSchemaTest {
    private val platform = TestPlatformServices()
    private val core = AppCore(platform.services)

    @AfterTest
    fun tearDown() = core.close()

    private suspend fun driver(): SqlDriver {
        assertIs<StartupState.Ready>(core.start())
        return core.connection.driver
    }

    private fun SqlDriver.strings(sql: String): List<String?> =
        executeQuery(null, sql, { cursor ->
            val out = mutableListOf<String?>()
            while (cursor.next().value) out += cursor.getString(0)
            QueryResult.Value(out)
        }, 0).value

    private fun SqlDriver.run(sql: String) = execute(null, sql, 0)

    private fun SqlDriver.columns(table: String): List<String> =
        strings("SELECT name FROM pragma_table_info('$table')").filterNotNull()

    private fun SqlDriver.album(
        item: String = ITEM,
        key: String = "quiet hours/the fixtures",
    ) {
        run(
            "INSERT INTO content_item (id, kind, source, local_ref, title, saved_at, created_at, updated_at) " +
                "VALUES ('$item', 'album', 'your_files', 'album:$key', 'Quiet Hours', 1, 1, 1)",
        )
        run("INSERT INTO music_album (item_id, album_key, created_at, updated_at) VALUES ('$item', '$key', 1, 1)")
    }

    private fun SqlDriver.folder(
        id: String = FOLDER,
        ref: String = "content://tree/1",
    ) = run(
        "INSERT INTO music_folder (id, platform_ref, created_at, updated_at) VALUES ('$id', '$ref', 1, 1)",
    )

    private fun SqlDriver.track(
        id: String = TRACK,
        ref: String = "doc:1",
    ) = run(
        "INSERT INTO music_track (id, album_id, folder_id, file_ref, sort_path, file_size, file_modified_at, " +
            "created_at, updated_at) VALUES ('$id', '$ITEM', '$FOLDER', '$ref', 'a/b.mp3', 10, 1, 1, 1)",
    )

    @Test
    fun theFolderTableHasTheColumnsOfTheDataModel() =
        runTest {
            assertEquals(
                listOf(
                    "id",
                    "platform_ref",
                    "display_name",
                    "access",
                    "last_scan_started_at",
                    "last_scan_finished_at",
                    "created_at",
                    "updated_at",
                ),
                driver().columns("music_folder"),
            )
        }

    @Test
    fun theAlbumTableHasTheColumnsOfTheDataModel() =
        runTest {
            assertEquals(
                listOf(
                    "item_id",
                    "album_key",
                    "title_missing",
                    "artist",
                    "artist_kind",
                    "release_date",
                    "genre",
                    "track_count",
                    "skipped_unplayable",
                    "skipped_unreadable",
                    "resume_track_id",
                    "created_at",
                    "updated_at",
                    "emptied_at",
                ),
                driver().columns("music_album"),
            )
        }

    @Test
    fun theTrackTableHasTheColumnsOfTheDataModelAndEventsCanNameATrack() =
        runTest {
            val driver = driver()
            assertEquals(
                listOf(
                    "id",
                    "album_id",
                    "folder_id",
                    "file_ref",
                    "sort_path",
                    "file_size",
                    "file_modified_at",
                    "title",
                    "artist",
                    "album_title",
                    "album_artist",
                    "release_date",
                    "genre",
                    "dir_ref",
                    "disc_number",
                    "track_number",
                    "duration_seconds",
                    "playable",
                    "skip_reason",
                    "state",
                    "progress_seconds",
                    "last_played_at",
                    "created_at",
                    "updated_at",
                ),
                driver.columns("music_track"),
            )
            assertTrue("track_id" in driver.columns("engagement_event"))
        }

    @Test
    fun aFolderIsAddedOnceAndAnAlbumKeyIsUnique() =
        runTest {
            val driver = driver()
            driver.folder()
            assertFailsWith<Exception> { driver.folder(id = "f2") }
            driver.album()
            assertFailsWith<Exception> { driver.album(item = "i2") }
        }

    @Test
    fun aFileIsOneTrackPerFolder() =
        runTest {
            val driver = driver()
            driver.folder()
            driver.album()
            driver.track()
            assertFailsWith<Exception> { driver.track(id = "t2") }
        }

    @Test
    fun numbersOutsideTheirRangesAreRefused() =
        runTest {
            val driver = driver()
            driver.folder()
            driver.album()
            driver.track()
            val bad =
                listOf(
                    "disc_number = 0",
                    "disc_number = 100",
                    "track_number = 0",
                    "track_number = 1000",
                    "progress_seconds = -1",
                    "file_size = -1",
                    "duration_seconds = -1",
                    "playable = 2",
                )
            for (change in bad) {
                assertFailsWith<Exception>(change) { driver.run("UPDATE music_track SET $change WHERE id = '$TRACK'") }
            }
            assertFailsWith<Exception> { driver.run("UPDATE music_album SET track_count = -1") }
            assertFailsWith<Exception> { driver.run("UPDATE music_album SET title_missing = 2") }
        }

    @Test
    fun deletingAnAlbumRemovesItsTracksAndKeepsItsHistory() =
        runTest {
            val driver = driver()
            driver.folder()
            driver.album()
            driver.track()
            driver.run(
                "INSERT INTO engagement_event (id, item_id, type, occurred_at, duration_seconds, created_at, " +
                    "track_id) VALUES ('e1', '$ITEM', 'time_spent', 1, 60, 1, '$TRACK')",
            )
            driver.run("DELETE FROM music_track WHERE id = '$TRACK'")
            assertEquals(listOf<String?>(null), driver.strings("SELECT track_id FROM engagement_event"))
            driver.track(id = "t3", ref = "doc:3")
            driver.run("DELETE FROM content_item WHERE id = '$ITEM'")
            assertEquals(listOf<String?>("0"), driver.strings("SELECT count(*) FROM music_album"))
            assertEquals(listOf<String?>("0"), driver.strings("SELECT count(*) FROM music_track"))
            assertEquals(listOf<String?>("1"), driver.strings("SELECT count(*) FROM music_folder"), "folders stay")
        }

    private companion object {
        const val ITEM = "a1b2c3d4-0000-4000-8000-000000000001"
        const val FOLDER = "f0000000-0000-4000-8000-000000000001"
        const val TRACK = "70000000-0000-4000-8000-000000000001"
    }
}
