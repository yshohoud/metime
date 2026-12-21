package app.metime.core.fixtures

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.fakes.LibraryFixtures
import app.metime.core.fakes.TestPlatformServices
import okio.Path

/**
 * Builds fixture databases (T034). Test-only: nothing here ships in release builds
 * (Constitution X). Debug builds get the sample library as a bundled file (T051, T052).
 */
object FixtureGenerator {
    /** Items in each schema fixture (every table populated), for migration tests (T102). */
    const val V1_ITEMS = 25

    /** The sample library used for performance checks and debug menus. */
    const val SAMPLE_ITEMS = 10_000

    suspend fun generate(
        target: Path,
        items: Int,
    ) {
        val platform = TestPlatformServices()
        val core = AppCore(platform.services)
        check(core.start() is StartupState.Ready)
        LibraryFixtures.populate(core.connection, items, longTitles = false)
        addSharingRows(core)
        addShowRows(core)
        addPlaylistRows(core)
        addAccessRows(core)
        addMusicRows(core)
        core.settings.setCrashReports(enabled = false, consentedAt = null)
        core.close()
        copyOut(platform, target)
    }

    /**
     * Schema v6 data (feature 007): a picked folder, an album with a numbered track part-way through,
     * an untagged track, a file that can't play here, and an event about a track, so the next
     * migration's fixture test covers them.
     */
    private fun addMusicRows(core: AppCore) {
        val driver = core.connection.driver
        val album = LibraryFixtures.item(12, longTitle = false).id
        val folder = "f0000000-0000-4000-8000-000000000001"
        val track = "70000000-0000-4000-8000-000000000001"
        listOf(
            "UPDATE content_item SET kind = 'album', source = 'your_files', url = NULL, identity_key = NULL, " +
                "local_ref = 'album:quiet hours/the fixtures', title = 'Quiet Hours', state = 'in_progress', " +
                "duration_seconds = 400 WHERE id = '$album'",
            "INSERT INTO music_folder (id, platform_ref, display_name, access, last_scan_started_at, " +
                "last_scan_finished_at, created_at, updated_at) VALUES ('$folder', " +
                "'content://com.android.externalstorage.documents/tree/1234-ABCD%3AMusic', 'Music', 'ok', " +
                "1764500000000, 1764500060000, 1764500000000, 1764500000000)",
            "INSERT INTO music_album (item_id, album_key, title_missing, artist, artist_kind, release_date, genre, " +
                "track_count, skipped_unplayable, skipped_unreadable, resume_track_id, created_at, " +
                "updated_at) VALUES " +
                "('$album', 'quiet hours/the fixtures', 0, 'The Fixtures', 'tag', '1987', 'Rock', 2, 1, 0, " +
                "'$track', 1764500000000, 1764500000000)",
            "INSERT INTO music_track (id, album_id, folder_id, file_ref, sort_path, file_size, file_modified_at, " +
                "title, artist, album_title, album_artist, release_date, genre, dir_ref, disc_number, track_number, " +
                "duration_seconds, playable, skip_reason, state, " +
                "progress_seconds, last_played_at, created_at, updated_at) VALUES ('$track', '$album', '$folder', " +
                "'1234-ABCD:Music/Quiet/01.mp3', 'Quiet/01.mp3', 4000000, 1764400000000, 'First Light', " +
                "'The Fixtures', 'Quiet Hours', 'The Fixtures', '1987', 'Rock', 'Quiet', 1, 1, 200, 1, NULL, " +
                "'in_progress', 90, 1764500000000, 1764500000000, 1764500000000)",
            "INSERT INTO music_track (id, album_id, folder_id, file_ref, sort_path, file_size, file_modified_at, " +
                "title, artist, album_title, album_artist, release_date, genre, dir_ref, disc_number, track_number, " +
                "duration_seconds, playable, skip_reason, state, " +
                "progress_seconds, last_played_at, created_at, updated_at) VALUES " +
                "('70000000-0000-4000-8000-000000000002', '$album', '$folder', '1234-ABCD:Music/Quiet/x.mp3', " +
                "'Quiet/x.mp3', 3000000, 1764400000000, NULL, NULL, 'Quiet Hours', 'The Fixtures', NULL, NULL, " +
                "'Quiet', NULL, " +
                "NULL, 200, 1, NULL, 'finished', 0, NULL, " +
                "1764500000000, 1764500000000)",
            "INSERT INTO music_track (id, album_id, folder_id, file_ref, sort_path, file_size, file_modified_at, " +
                "title, artist, album_title, album_artist, release_date, genre, dir_ref, disc_number, track_number, " +
                "duration_seconds, playable, skip_reason, state, " +
                "progress_seconds, last_played_at, created_at, updated_at) VALUES " +
                "('70000000-0000-4000-8000-000000000003', '$album', '$folder', '1234-ABCD:Music/Quiet/old.wma', " +
                "'Quiet/old.wma', 2000000, 1764400000000, 'Old Song', NULL, 'Quiet Hours', 'The Fixtures', " +
                "NULL, NULL, " +
                "'Quiet', 1, 3, NULL, 0, 'cant_play_here', " +
                "'unplayed', 0, NULL, 1764500000000, 1764500000000)",
            "INSERT INTO engagement_event (id, item_id, type, occurred_at, duration_seconds, is_estimated, " +
                "created_at, episode_id, track_id) VALUES ('70000000-0000-4000-8000-0000000000e1', '$album', " +
                "'time_spent', 1764500000000, 90, 0, 1764500000000, NULL, '$track')",
        ).forEach { driver.execute(null, it, 0) }
    }

    /**
     * Schema v5 data (2026-12-10): Facebook items that are public and embeddable, private and not
     * embeddable, and one with a value from a newer version, so the next migration's fixture test
     * covers both columns.
     */
    private fun addAccessRows(core: AppCore) {
        val driver = core.connection.driver
        val item = { n: Int -> LibraryFixtures.item(n, longTitle = false).id }
        listOf(
            "UPDATE content_item SET source = 'facebook', visibility = 'public', embeddable = 1 WHERE id = '${item(
                9,
            )}'",
            "UPDATE content_item SET source = 'facebook', visibility = 'private', embeddable = 0 WHERE id = '${item(
                10,
            )}'",
            "UPDATE content_item SET source = 'facebook', visibility = 'friends' WHERE id = '${item(11)}'",
        ).forEach { driver.execute(null, it, 0) }
    }

    /**
     * Schema v2 data (feature 003), so the next migration's fixture test covers it: an item marked as
     * deleted, items saved by sharing (shared text and sharing app), and queued lookups.
     */
    private fun addSharingRows(core: AppCore) {
        val driver = core.connection.driver
        val item = { n: Int -> LibraryFixtures.item(n, longTitle = false).id }
        listOf(
            "UPDATE content_item SET deleted_at = 1764500000000 WHERE id = '${item(3)}'",
            // A deleted item may share its link with a live one: the state the partial index allows.
            "UPDATE content_item SET deleted_at = 1764500000000, url = (SELECT url FROM content_item WHERE id = " +
                "'${item(6)}'), identity_key = (SELECT identity_key FROM content_item WHERE id = '${item(6)}') " +
                "WHERE id = '${item(7)}'",
            "UPDATE content_item SET shared_text = 'Watch this', shared_from_app = 'youtube', " +
                "shared_from_basis = 'reported' WHERE id = '${item(1)}'",
            "UPDATE content_item SET shared_from_app = 'android:com.example.reader', " +
                "shared_from_basis = 'inferred' WHERE id = '${item(2)}'",
            "INSERT INTO details_lookup (item_id, purpose, attempts, next_attempt_at, last_outcome, created_at, " +
                "updated_at) VALUES ('${item(
                    4,
                )}', 'details', 2, 1764500300000, 'timeout', 1764500000000, 1764500000000)",
            "INSERT INTO details_lookup (item_id, purpose, attempts, next_attempt_at, last_outcome, created_at, " +
                "updated_at) VALUES ('${item(
                    5,
                )}', 'keep_picture', 0, 1764500000000, NULL, 1764500000000, 1764500000000)",
        ).forEach { driver.execute(null, it, 0) }
    }

    /**
     * Schema v3 data (feature 005): a podcast with two episodes (one played, one no longer in the
     * feed) and an event about an episode, so the next migration's fixture test covers them.
     */
    private fun addShowRows(core: AppCore) {
        val driver = core.connection.driver
        val show = LibraryFixtures.item(8, longTitle = false).id
        val played = "5e0e0000-0000-4000-8000-000000000001"
        val removed = "5e0e0000-0000-4000-8000-000000000002"
        listOf(
            "UPDATE content_item SET kind = 'show', source = 'rss', url = 'https://example.com/feed.xml', " +
                "identity_key = 'show:https://example.com/feed.xml' WHERE id = '$show'",
            "INSERT INTO feed_show (item_id, show_type, feed_url, author, description, web_url, artwork_url, etag, " +
                "last_modified, last_checked_at, last_success_at, last_outcome, needs_sign_in, has_credentials, " +
                "episode_count, new_count, first_filled, older_not_kept, created_at, updated_at) VALUES ('$show', " +
                "'podcast', 'https://example.com/feed.xml', 'Example', '<p>About</p>', 'https://example.com', " +
                "'https://example.com/art.jpg', '\"abc\"', 'Mon, 01 Dec 2025 10:00:00 GMT', 1764500000000, " +
                "1764500000000, 'ok', 0, 1, 2, 1, 1, 0, 1764500000000, 1764500000000)",
            "INSERT INTO feed_episode (id, show_id, episode_key, title, summary, content, content_is_full, " +
                "published_at, feed_order, duration_seconds, media_url, media_type, media_mime, " +
                "web_url, artwork_url, " +
                "state, progress_seconds, is_new, in_feed, first_seen_at, updated_at) VALUES ('$played', '$show', " +
                "'guid-1', 'Episode one', 'Summary', '<p>Notes</p>', 1, 1764400000000, 0, 1800, " +
                "'https://example.com/1.mp3', 'audio', 'audio/mpeg', 'https://example.com/1', NULL, 'in_progress', " +
                "300, 0, 1, 1764500000000, 1764500000000)",
            "INSERT INTO feed_episode (id, show_id, episode_key, title, summary, content, content_is_full, " +
                "published_at, feed_order, duration_seconds, media_url, media_type, media_mime, " +
                "web_url, artwork_url, " +
                "state, progress_seconds, is_new, in_feed, first_seen_at, updated_at) VALUES ('$removed', '$show', " +
                "'guid-0', 'Episode zero', NULL, NULL, 0, NULL, 1, NULL, NULL, NULL, NULL, NULL, NULL, 'finished', " +
                "0, 1, 0, 1764500000000, 1764500000000)",
            "INSERT INTO engagement_event (id, item_id, type, occurred_at, duration_seconds, is_estimated, " +
                "created_at, episode_id) VALUES ('5e0e0000-0000-4000-8000-0000000000e1', '$show', 'time_spent', " +
                "1764500000000, 120, 0, 1764500000000, '$played')",
        ).forEach { driver.execute(null, it, 0) }
    }

    /**
     * Schema v4 data (feature 006): an episode in a playlist, a playlist stopped part-way (resume
     * place, "from the beginning"), and a deleted playlist, so the next migration's fixture test
     * covers them.
     */
    private fun addPlaylistRows(core: AppCore) {
        val driver = core.connection.driver
        val first = LibraryFixtures.playlist(1).id
        val second = LibraryFixtures.playlist(2).id
        val episode = "5e0e0000-0000-4000-8000-000000000001"
        val entry = "5e0e0000-0000-4000-8000-0000000000f1"
        listOf(
            "INSERT INTO playlist_entry (id, playlist_id, item_id, episode_id, position, added_at) VALUES " +
                "('$entry', '$first', NULL, '$episode', " +
                "(SELECT max(position) + 1 FROM playlist_entry WHERE playlist_id = '$first'), 1764500000000)",
            "UPDATE playlist SET resume_entry_id = '$entry', play_from_start = 1 WHERE id = '$first'",
            // Deleted far in the future, so the start-up purge leaves it and migrations must carry it.
            "INSERT INTO playlist (id, name, sort_index, created_at, updated_at, deleted_at) VALUES " +
                "('5e0e0000-0000-4000-8000-0000000000d1', 'Deleted', 3, 1764500000000, 1764500000000, 4102444800000)",
            "UPDATE playlist SET name = 'Évening run 🎧' WHERE id = '$second'",
        ).forEach { driver.execute(null, it, 0) }
    }

    /** The varied sample library (feature 002 research.md R12), saved relative to [newestSavedAt]. */
    suspend fun generateSample(
        target: Path,
        newestSavedAt: Long,
    ) {
        val platform = TestPlatformServices()
        val core = AppCore(platform.services)
        check(core.start() is StartupState.Ready)
        SampleLibrary.populate(core.connection, SAMPLE_ITEMS, newestSavedAt)
        core.settings.setCrashReports(enabled = false, consentedAt = null)
        core.close()
        copyOut(platform, target)
    }

    private fun copyOut(
        platform: TestPlatformServices,
        target: Path,
    ) {
        val fs = platform.services.fileSystem
        target.parent?.let { fs.createDirectories(it) }
        fs.delete(target, mustExist = false)
        fs.copy(platform.locations.libraryDb, target)
    }
}
