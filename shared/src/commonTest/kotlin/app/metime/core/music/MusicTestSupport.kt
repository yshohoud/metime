package app.metime.core.music

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.feed.DeleteResult
import app.metime.core.feed.FeedItem
import app.metime.core.library.model.ItemKind
import okio.Path.Companion.toPath
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull

/**
 * A core and the fixture music folder of research R12, as an app would hand it over. Tests act and
 * look only through what the apps use: the Library feed, an album's screen and the Library's Delete.
 */
internal class MusicTestSupport(
    val platform: TestPlatformServices = TestPlatformServices(),
    val core: AppCore = AppCore(platform.services),
) {
    val music: Music get() = core.music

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
        covers: Map<String, Int> = emptyMap(),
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
                            cover = covers[it.sortPath]?.let { side -> cover(it.sortPath, side) },
                            playable = playable,
                            skip = if (playable) null else SkipReason.CantPlayHere,
                        )
                    },
                )
            }
        return music.finishScan(ticket, complete = true)
    }

    /** A cover the app reduced from a picture [side] pixels on its long side, written where the app writes them. */
    private fun cover(
        path: String,
        side: Int,
    ): CoverCandidate {
        val dir = music.coverDirectory.toPath()
        platform.fileSystem.createDirectories(dir)
        val file = dir / (path.replace('/', '_') + ".jpg")
        platform.fileSystem.write(file) { writeUtf8("IMG-$path") }
        return CoverCandidate(file.toString(), side)
    }

    /** The albums the Library shows (deleted ones aren't there). */
    suspend fun libraryAlbums(): List<FeedItem> =
        core.libraryFeed
            .firstPage(limit = MUSIC_TEST_LIBRARY_LIMIT)
            .items
            .filter { it.kind == ItemKind.Album }

    /** The Library card of the album titled [title]; there must be exactly one. */
    suspend fun album(title: String): FeedItem = libraryAlbums().single { it.title == title }

    /** What the album's screen shows; it must still be there. */
    suspend fun detail(album: FeedItem): AlbumDetail = assertNotNull(music.album(album.id))

    suspend fun detail(title: String): AlbumDetail = detail(album(title))

    /** Whether the Library shows the album with [itemId]. */
    suspend fun inLibrary(itemId: String): Boolean = libraryAlbums().any { it.id == itemId }

    /** What the Library's Delete does. */
    suspend fun delete(album: FeedItem) = assertEquals(DeleteResult.Deleted, core.items.delete(album.id))

    companion object {
        /** More than any test adds, so the first page is the whole Library. */
        private const val MUSIC_TEST_LIBRARY_LIMIT = 500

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
