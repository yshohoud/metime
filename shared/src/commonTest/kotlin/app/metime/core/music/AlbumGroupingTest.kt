package app.metime.core.music

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Feature 007 T015 (research R2, FR-010–FR-014): tracks become albums by their tags only. */
class AlbumGroupingTest {
    @Suppress("LongParameterList") // A file's tags, each with a default, named at each call.
    private fun track(
        ref: String,
        dir: String = "Album",
        folder: String = "f1",
        album: String? = "Quiet Hours",
        albumArtist: String? = "The Fixtures",
        artist: String? = "The Fixtures",
        title: String? = "Song $ref",
        number: Int? = null,
        disc: Int? = null,
        date: String? = null,
        genre: String? = null,
        playable: Boolean = true,
    ) = GroupInput(
        folderId = folder,
        fileRef = ref,
        dirRef = dir,
        sortPath = "$dir/$ref.mp3",
        tags =
            CleanTags(
                title = title,
                artist = artist,
                album = album,
                albumArtist = albumArtist,
                trackNumber = number,
                discNumber = disc,
                releaseDate = TagValues.releaseDate(date),
                genre = genre,
            ),
        playable = playable,
    )

    private fun group(vararg tracks: GroupInput) = AlbumGrouping.group(tracks.toList())

    @Test
    fun tracksWithTheSameAlbumAndAlbumArtistAreOneAlbum() {
        val albums = group(track("a", number = 2), track("b", number = 1))
        assertEquals(1, albums.size)
        assertEquals("Quiet Hours", albums.single().title)
        assertEquals("The Fixtures", albums.single().artist)
        assertEquals(ArtistKind.Tag, albums.single().artistKind)
        assertEquals(listOf("b", "a"), albums.single().tracks.map { it.fileRef })
    }

    @Test
    fun folderAndFileNamesNeverNameOrGroupAnAlbum() {
        // Two folders named after the wrong albums, holding the same tagged album: one album.
        val albums = group(track("a", dir = "Wrong Name"), track("b", dir = "Other Wrong Name"))
        assertEquals(1, albums.size)
        assertEquals("Quiet Hours", albums.single().title)
        // A file with no album tag isn't named after its folder or file.
        val untagged =
            group(track("x", dir = "Greatest Hits", album = null, albumArtist = null, artist = null, title = null))
        assertNull(untagged.single().title)
        assertNull(
            untagged
                .single()
                .tracks
                .single()
                .title,
        )
        assertNull(untagged.single().artist)
        assertEquals(ArtistKind.Unknown, untagged.single().artistKind)
    }

    @Test
    fun spellingVariantsOfTheSameAlbumAreOne() {
        val albums =
            group(
                track("a", album = "Quiet Hours", albumArtist = "The Fixtures"),
                track("b", album = "quiet  hours", albumArtist = "THE FIXTURES"),
            )
        assertEquals(1, albums.size)
        assertEquals("Quiet Hours", albums.single().title, "the first track's spelling is shown")
    }

    @Test
    fun discsInSeparateFoldersAreOneAlbumInDiscOrder() {
        val albums =
            group(
                track("b1", dir = "Disc 2", disc = 2, number = 1),
                track("a2", dir = "Disc 1", disc = 1, number = 2),
                track("a1", dir = "Disc 1", disc = 1, number = 1),
            )
        assertEquals(listOf("a1", "a2", "b1"), albums.single().tracks.map { it.fileRef })
    }

    @Test
    fun withoutAnAlbumArtistTheSharedTrackArtistIsTheAlbumArtist() {
        val albums =
            group(
                track("a", dir = "Disc 1", albumArtist = null, artist = "Solo"),
                track("b", dir = "Disc 2", albumArtist = null, artist = "Solo"),
            )
        assertEquals(1, albums.size)
        assertEquals("Solo", albums.single().artist)
        assertEquals(ArtistKind.Tag, albums.single().artistKind)
    }

    @Test
    fun differentArtistsAndNoAlbumArtistIsVariousArtists() {
        val albums =
            group(
                track("a", album = "Mixed Bag", albumArtist = null, artist = "Singer One"),
                track("b", album = "Mixed Bag", albumArtist = null, artist = "Singer Two"),
            )
        assertEquals(1, albums.size)
        assertEquals(ArtistKind.Various, albums.single().artistKind)
        assertNull(albums.single().artist)
    }

    @Test
    fun theSameTitleByDifferentAlbumArtistsIsTwoAlbums() {
        val albums =
            group(
                track("a", album = "Greatest Hits", albumArtist = "One"),
                track("b", album = "Greatest Hits", albumArtist = "Two"),
            )
        assertEquals(2, albums.size)
    }

    @Test
    fun untaggedFilesAreOneUnknownAlbumPerFolderTheySitIn() {
        val albums =
            group(
                track("a", dir = "Loose", album = null, albumArtist = null),
                track("b", dir = "Loose", album = null, albumArtist = null),
                track("c", dir = "Elsewhere", album = null, albumArtist = null),
            )
        assertEquals(2, albums.size)
        assertTrue(albums.all { it.title == null })
        assertEquals(setOf(2, 1), albums.map { it.tracks.size }.toSet())
    }

    @Test
    fun unnumberedTracksFollowNumberedOnesInAStableOrder() {
        val albums =
            group(
                track("z", number = null),
                track("b", number = 2),
                track("m", number = null),
                track("a", number = 1),
            )
        assertEquals(listOf("a", "b", "m", "z"), albums.single().tracks.map { it.fileRef })
    }

    @Test
    fun theEarliestDateIsKeptAtItsPrecision() {
        val albums = group(track("a", date = "2006"), track("b", date = "2005-01-25"), track("c", date = "2005"))
        assertEquals("2005-01-25", albums.single().releaseDate?.iso)
    }

    @Test
    fun theMostCommonGenreIsTheAlbums() {
        val albums = group(track("a", genre = "Pop"), track("b", genre = "Rock"), track("c", genre = "Rock"))
        assertEquals("Rock", albums.single().genre)
    }

    @Test
    fun keysAreStableAndIgnoreSpelling() {
        val one = group(track("a")).single().key
        val two = group(track("b", album = "QUIET HOURS", dir = "Elsewhere")).single().key
        assertEquals(one, two)
    }

    @Test
    fun unplayableFilesStayWithTheirAlbumAsSkipped() {
        val albums = group(track("a"), track("b", playable = false))
        assertEquals(1, albums.single().tracks.count { !it.playable })
        assertEquals(1, albums.single().playableCount)
    }

    @Test
    fun anAlbumWithoutAnyPlayableFileIsMarkedSo() {
        assertEquals(0, group(track("a", playable = false)).single().playableCount)
    }
}
