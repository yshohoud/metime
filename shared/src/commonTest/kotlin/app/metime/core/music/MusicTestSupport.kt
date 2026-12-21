package app.metime.core.music

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.fakes.TestPlatformServices
import app.metime.db.Music_album
import app.metime.db.Music_track
import kotlin.test.assertIs
import kotlin.test.assertNotNull

/** A core and the fixture music folder of research R12, as an app would hand it over. */
internal class MusicTestSupport(
    val platform: TestPlatformServices = TestPlatformServices(),
) {
    val core = AppCore(platform.services)
    val music: Music get() = core.music
    private val db get() = core.connection.database

    suspend fun start(): MusicTestSupport = also { assertIs<StartupState.Ready>(core.start()) }

    fun close() = core.close()

    /** Adds [ref] and scans [files] (path to tags) as one batch; returns the folder id. */
    suspend fun addAndScan(
        files: Map<String, TrackTags?>,
        ref: String = "content://tree/music",
        unplayable: Set<String> = emptySet(),
    ): String {
        val folder = assertIs<AddFolderResult.Added>(music.addFolder(ref, "Music")).folderId
        scan(folder, files, unplayable)
        return folder
    }

    /** One complete scan of [files]: lists them, reads what the core asks for, finishes. */
    suspend fun scan(
        folder: String,
        files: Map<String, TrackTags?>,
        unplayable: Set<String> = emptySet(),
        sizes: Map<String, Long> = emptyMap(),
        batch: Int = 25,
    ): ScanSummary {
        val ticket = assertNotNull(music.beginScan(folder, ScanReason.ADDED))
        val listed =
            files.keys.sorted().map {
                ListedFile(fileRef = "ref:$it", sortPath = it, size = sizes[it] ?: 100L, modifiedAt = 1L)
            }
        val wanted = music.listing(ticket, listed).toSet()
        listed
            .filter { it.fileRef in wanted }
            .chunked(batch)
            .forEach { chunk ->
                music.tags(
                    ticket,
                    chunk.map {
                        val playable = it.sortPath !in unplayable
                        ReadFile(
                            fileRef = it.fileRef,
                            tags = files.getValue(it.sortPath),
                            playable = playable,
                            skip = if (playable) null else SkipReason.CantPlayHere,
                        )
                    },
                )
            }
        return music.finishScan(ticket, complete = true)
    }

    fun albums(): List<Music_album> = db.musicAlbumQueries.all().executeAsList()

    fun album(title: String): Music_album =
        albums().single {
            db.contentItemQueries
                .selectById(it.item_id)
                .executeAsOne()
                .title == title
        }

    fun tracks(album: Music_album): List<Music_track> = db.musicTrackQueries.inAlbum(album.item_id).executeAsList()

    fun item(album: Music_album) = db.contentItemQueries.selectById(album.item_id).executeAsOne()

    companion object {
        @Suppress("LongParameterList") // A file's tags, each with a default, named at each call.
        fun tags(
            title: String?,
            album: String? = "Quiet Hours",
            albumArtist: String? = "The Fixtures",
            artist: String? = "The Fixtures",
            track: String? = null,
            disc: String? = null,
            date: String? = null,
            genre: String? = null,
            millis: Long? = 200_000,
        ) = TrackTags(title, artist, album, albumArtist, track, disc, date, genre, millis)

        /** The fixture folder's tags (scripts/make-music-fixtures.sh), by path. */
        val FIXTURE: Map<String, TrackTags?> =
            mapOf(
                "Wrong Folder Name/c.mp3" to tags("First Light", track = "1/3", date = "1987", genre = "(17)"),
                "Wrong Folder Name/a.mp3" to tags("Second Wind", track = "2/3", date = "1987", genre = "(17)"),
                "Wrong Folder Name/b.mp3" to tags("Third Time", track = "3/3", date = "1987", genre = "Rock"),
                "Disc 2/01.m4a" to
                    tags(
                        "Side B Opener",
                        "Two Sides",
                        "Split Band",
                        "Split Band",
                        "1/1",
                        "2/2",
                        "2005-01-25T00:00:00Z",
                    ),
                "Disc 1/02.m4a" to
                    tags(
                        "Side A Closer",
                        "Two Sides",
                        "Split Band",
                        "Split Band",
                        "2/2",
                        "1/2",
                        "2005-01-25T00:00:00Z",
                    ),
                "Disc 1/01.m4a" to
                    tags(
                        "Side A Opener",
                        "Two Sides",
                        "Split Band",
                        "Split Band",
                        "1/2",
                        "1/2",
                        "2005-01-25T00:00:00Z",
                    ),
                "Mix/one.mp3" to tags("Song One", "Mixed Bag", null, "Singer One", "1"),
                "Mix/two.mp3" to tags("Song Two", "Mixed Bag", null, "Singer Two", "2"),
                "Loose/untagged.mp3" to TrackTags(durationMillis = 3_000),
                "Loose/old.wma" to tags("Not Playable", millis = null),
            )
    }
}
