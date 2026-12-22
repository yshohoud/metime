package app.metime.core.fakes

import app.metime.core.AppCore
import app.metime.core.feed.ChangeResult
import app.metime.core.feed.NewItem
import app.metime.core.library.LibraryConnection
import app.metime.core.library.model.ContentItem
import app.metime.core.library.model.EngagementEvent
import app.metime.core.library.model.EventType
import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.Note
import app.metime.core.library.model.Playlist
import app.metime.core.library.model.PlaylistEntry
import app.metime.core.library.model.toRow
import app.metime.core.playlists.PlaylistAddResult
import app.metime.core.playlists.PlaylistCreateResult
import app.metime.core.playlists.PlaylistTarget
import okio.FileSystem
import okio.Path
import okio.use
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

/** Deterministic test data (Constitution IX: tests create their own data). */
object LibraryFixtures {
    private const val BASE_TIME = 1_764_000_000_000L

    fun id(
        n: Int,
        salt: Int = 0,
    ): String {
        val hex = (n.toLong() * 7919 + salt).toString(16).padStart(12, '0').takeLast(12)
        return "00000000-0000-4000-8${salt.toString(16).padStart(3, '0').takeLast(3)}-$hex"
    }

    fun item(
        n: Int,
        longTitle: Boolean = true,
    ): ContentItem =
        ContentItem(
            id = id(n, 1),
            kind = if (n % 5 == 0) ItemKind.PodcastEpisode else ItemKind.Video,
            source = if (n % 5 == 0) "podcast" else "youtube",
            url = "https://example.com/watch/$n",
            identityKey = "https://example.com/watch/$n",
            localRef = null,
            // Long titles fill pages, so damaging a page range affects a realistic number of rows.
            title = if (longTitle) "Sample item $n " + "x".repeat(150) else "Sample item $n",
            thumbnailUrl = null,
            durationSeconds = 600L + n,
            savedAt = BASE_TIME + n,
            createdAt = BASE_TIME + n,
            updatedAt = BASE_TIME + n,
        )

    fun note(
        n: Int,
        itemId: String,
    ): Note = Note(id(n, 2), itemId, "Note $n", BASE_TIME + n, BASE_TIME + n)

    fun playlist(n: Int): Playlist = Playlist(id(n, 3), "Playlist $n", n.toLong(), BASE_TIME, BASE_TIME)

    fun event(
        n: Int,
        itemId: String,
    ): EngagementEvent =
        EngagementEvent(
            id(n, 4),
            itemId,
            EventType.TimeSpent,
            BASE_TIME + n,
            60,
            isEstimated = n % 2 == 0,
            createdAt =
                BASE_TIME + n,
        )

    /**
     * Fills [core]'s open library the way the app does (the user's rule: tests act through the app's
     * own code): [items] items saved one second apart by [clock], each marked finished once (its
     * "finished" event) and placed in one of two playlists. Each item also gets one note, the one
     * thing written directly: the app has no way to write a note yet. Returns the items' ids, oldest
     * first; item n of [item] is at index n - 1, with the same kind, source, address and title.
     */
    suspend fun populate(
        core: AppCore,
        clock: FakeClock,
        items: Int,
        longTitles: Boolean = true,
    ): List<String> {
        val playlists =
            listOf(playlist(1), playlist(2)).map {
                assertIs<PlaylistCreateResult.Created>(core.playlists.create(it.name)).playlistId
            }
        return (1..items).map { n ->
            clock.advance(1.seconds)
            val fixture = item(n, longTitles)
            val id =
                core.items.add(
                    NewItem(
                        fixture.kind,
                        fixture.source,
                        fixture.url!!,
                        fixture.title,
                        fixture.thumbnailUrl,
                        fixture.durationSeconds,
                    ),
                )
            assertEquals(ChangeResult.Changed, core.items.markFinished(id))
            assertIs<PlaylistAddResult.Added>(core.playlists.add(playlists[n % 2], PlaylistTarget.Item(id)))
            // No notes API in the app yet: the note is the one row written directly.
            core.connection.database.noteQueries
                .insert(note(n, id).toRow())
            id
        }
    }

    /**
     * Fills an open library with [items] items, one note and one event per item, and two playlists,
     * by writing rows directly. Only for bulk fixtures (thousands of items, performance and size
     * tests), where saving each through the app would be impractically slow; everything else uses
     * the [populate] that goes through the app.
     */
    fun populate(
        connection: LibraryConnection,
        items: Int,
        longTitles: Boolean = true,
    ) {
        val db = connection.database
        db.transaction {
            val playlists = listOf(playlist(1), playlist(2))
            playlists.forEach { db.playlistQueries.insertPlaylist(it.toRow()) }
            for (n in 1..items) {
                val item = item(n, longTitles)
                db.contentItemQueries.insert(item.toRow())
                db.noteQueries.insert(note(n, item.id).toRow())
                db.engagementEventQueries.insert(event(n, item.id).toRow())
                val playlist = playlists[n % 2]
                db.playlistQueries.insertEntry(
                    PlaylistEntry(id(n, 5), playlist.id, item.id, null, (n / 2).toLong(), BASE_TIME).toRow(),
                )
            }
        }
    }

    /**
     * Damages the last [count] pages, which hold rows rather than the schema: the schema table spans
     * several pages interleaved with the tables' root pages near the start of the file, so damaging
     * "the middle" can hit it depending on the schema's size (feature 003 made it larger).
     */
    fun damageDataPages(
        fileSystem: FileSystem,
        db: Path,
        count: Int = 3,
        pageSize: Int = 4096,
    ) {
        val pages = (fileSystem.metadata(db).size!! / pageSize).toInt()
        damagePages(fileSystem, db, fromPage = pages - count, toPage = pages, pageSize = pageSize)
    }

    /** Overwrites pages [fromPage, toPage) of a closed database file with garbage. */
    fun damagePages(
        fileSystem: FileSystem,
        db: Path,
        fromPage: Int,
        toPage: Int,
        pageSize: Int = 4096,
    ) {
        fileSystem.openReadWrite(db).use { handle ->
            val garbage = ByteArray(pageSize) { (it * 31 + 7).toByte() }
            for (page in fromPage until toPage) {
                if (page.toLong() * pageSize >= handle.size()) break
                handle.write(page.toLong() * pageSize, garbage, 0, pageSize)
            }
        }
    }

    /** Overwrites the SQLite header so the file is no longer recognized as a database. */
    fun destroyHeader(
        fileSystem: FileSystem,
        db: Path,
    ) {
        fileSystem.openReadWrite(db).use { handle ->
            val garbage = ByteArray(100) { 0x42 }
            handle.write(0, garbage, 0, garbage.size)
        }
    }

    fun randomId(): String = Uuid.random().toString()
}
