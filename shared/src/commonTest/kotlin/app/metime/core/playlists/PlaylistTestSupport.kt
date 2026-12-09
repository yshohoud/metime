package app.metime.core.playlists

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.fakes.LibraryFixtures
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.library.model.ContentItem
import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.toRow
import kotlin.test.assertIs

/** A started core and quick ways to make what playlists hold (Constitution IX: tests make their data). */
internal class PlaylistTestSupport(
    val platform: TestPlatformServices = TestPlatformServices(),
) {
    val core = AppCore(platform.services)

    suspend fun start(): PlaylistTestSupport = also { assertIs<StartupState.Ready>(core.start()) }

    fun repository(): PlaylistsRepository = PlaylistsRepository(core.connection) { now() }

    fun now(): Long = platform.clock.now().toEpochMilliseconds()

    /** A Library item; YouTube videos by default (they play in the embed viewer). */
    fun item(
        n: Int,
        kind: ItemKind = ItemKind.Video,
        source: String = "youtube",
        url: String = "https://www.youtube.com/watch?v=abcdefghi${n.toString().padStart(2, '0')}",
        durationSeconds: Long? = 600L + n,
        state: String = "unplayed",
    ): String {
        val item: ContentItem =
            LibraryFixtures.item(n, longTitle = false).copy(
                kind = kind,
                source = source,
                url = url,
                identityKey = url,
                durationSeconds = durationSeconds,
            )
        core.connection.database.contentItemQueries
            .insert(item.toRow())
        if (state != "unplayed") {
            core.connection.driver.execute(null, "UPDATE content_item SET state = '$state' WHERE id = '${item.id}'", 0)
        }
        return item.id
    }

    /** A followed podcast with [episodes] audio episodes; returns the show's item id and the episodes' ids. */
    fun show(
        n: Int,
        episodes: Int,
        media: String? = "audio",
    ): Pair<String, List<String>> {
        val showId = LibraryFixtures.id(n, 9)
        val now = now()
        val driver = core.connection.driver
        driver.execute(
            null,
            "INSERT INTO content_item (id, kind, source, url, identity_key, title, saved_at, created_at, updated_at) " +
                "VALUES ('$showId', 'show', 'rss', 'https://feeds.example.com/$n.xml', 'show:$n', 'Show $n', $now, " +
                "$now, $now)",
            0,
        )
        driver.execute(
            null,
            "INSERT INTO feed_show (item_id, feed_url, created_at, updated_at) " +
                "VALUES ('$showId', 'https://feeds.example.com/$n.xml', $now, $now)",
            0,
        )
        val ids =
            (1..episodes).map { e ->
                val id = LibraryFixtures.id(n * 1000 + e, 10)
                val mediaColumns =
                    if (media == null) {
                        "NULL, NULL"
                    } else {
                        "'https://media.example.com/$n/$e.mp3', '$media'"
                    }
                driver.execute(
                    null,
                    "INSERT INTO feed_episode (id, show_id, episode_key, title, feed_order, duration_seconds, " +
                        "media_url, media_type, web_url, first_seen_at, updated_at) VALUES ('$id', '$showId', " +
                        "'key-$e', 'Episode $e', $e, 1800, $mediaColumns, 'https://example.com/$n/$e', $now, $now)",
                    0,
                )
                id
            }
        return showId to ids
    }

    fun close() = core.close()
}
