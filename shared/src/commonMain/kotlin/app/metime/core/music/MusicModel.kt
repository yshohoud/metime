package app.metime.core.music

/** A value stored as text; an unknown one (from a newer version) is kept as it is. */
sealed interface MusicStoredValue {
    val raw: String
}

// Feature 007 (data-model.md, contracts/local-music-api.md, contracts/folder-scan.md). No type here
// shows a title, name, path or file reference in toString() (FR-050, Constitution X).

/** Whether MeTime can reach a picked folder (data-model.md music_folder.access). */
sealed interface FolderAccess : MusicStoredValue {
    data object Ok : FolderAccess {
        override val raw = "ok"
    }

    /** The card is out or the folder was moved: the albums are kept and come back with it. */
    data object Unreachable : FolderAccess {
        override val raw = "unreachable"
    }

    /** The permission was taken back: the user must choose the folder again. */
    data object Revoked : FolderAccess {
        override val raw = "revoked"
    }

    data class Unknown(override val raw: String) : FolderAccess

    companion object {
        private val known = listOf(Ok, Unreachable, Revoked)

        fun from(raw: String): FolderAccess = known.firstOrNull { it.raw == raw } ?: Unknown(raw)
    }
}

/** Where an album's artist came from (data-model.md music_album.artist_kind). */
sealed interface ArtistKind : MusicStoredValue {
    /** The album artist tag, or the one track artist every track shares. */
    data object Tag : ArtistKind {
        override val raw = "tag"
    }

    /** Tracks by different artists and no album artist: shown as "Various artists". */
    data object Various : ArtistKind {
        override val raw = "various"
    }

    /** No artist tag at all: shown as "Unknown artist". */
    data object Unknown : ArtistKind {
        override val raw = "unknown"
    }

    data class Other(override val raw: String) : ArtistKind

    companion object {
        private val known = listOf(Tag, Various, Unknown)

        fun from(raw: String): ArtistKind = known.firstOrNull { it.raw == raw } ?: Other(raw)
    }
}

/** Why a file isn't one of an album's playable tracks (data-model.md music_track.skip_reason). */
sealed interface SkipReason : MusicStoredValue {
    /** A format this platform can't play (WMA everywhere; Ogg on iPhone). */
    data object CantPlayHere : SkipReason {
        override val raw = "cant_play_here"
    }

    /** Its tags couldn't be read. */
    data object CantRead : SkipReason {
        override val raw = "cant_read"
    }

    data class Unknown(override val raw: String) : SkipReason

    companion object {
        private val known = listOf(CantPlayHere, CantRead)

        fun from(raw: String): SkipReason = known.firstOrNull { it.raw == raw } ?: Unknown(raw)
    }
}

/**
 * The placeholder an app shows when a tag is missing (FR-014): names come only from tags (FR-010),
 * never from file or folder names. The apps own the localised text.
 */
enum class NamePlaceholder {
    UNKNOWN_ALBUM,
    UNKNOWN_ARTIST,
    VARIOUS_ARTISTS,

    /** "Track 3": a track with a number and no title. */
    TRACK_NUMBER,
    UNTITLED_TRACK,
}

/**
 * A file the app found while walking a picked folder (contracts/folder-scan.md ListedFile).
 * [sortPath] is its path relative to the folder: for ordering and grouping only, never shown.
 */
data class ListedFile(
    val fileRef: String,
    val sortPath: String,
    val size: Long,
    val modifiedAt: Long,
) {
    override fun toString(): String = "ListedFile(size=$size)"
}

/** A file's tags as the platform read them, raw (contracts/folder-scan.md TrackTags). */
data class TrackTags(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val albumArtist: String? = null,
    /** "3" or "3/12". */
    val trackNumber: String? = null,
    val discNumber: String? = null,
    /** "1987" or "2005-01-25T00:00:00Z". */
    val date: String? = null,
    /** "Rock", "(17)" or "17". */
    val genre: String? = null,
    val durationMillis: Long? = null,
) {
    override fun toString(): String = "TrackTags(…)"
}

/** A reduced cover the app wrote for the core to keep (contracts/folder-scan.md CoverCandidate). */
data class CoverCandidate(
    /** A JPEG of at most 1,024 px in the core's work folder. */
    val jpegPath: String,
    /** The picture's long side before it was reduced, in pixels; 0 when unknown. */
    val side: Int = 0,
) {
    override fun toString(): String = "CoverCandidate"
}

/** A file whose tags the app read (contracts/folder-scan.md ReadFile). */
data class ReadFile(
    val fileRef: String,
    val tags: TrackTags?,
    val cover: CoverCandidate? = null,
    val playable: Boolean = true,
    val skip: SkipReason? = null,
) {
    override fun toString(): String = "ReadFile(playable=$playable, skip=$skip)"
}

/** A track's tags, cleaned and parsed (research R8): what grouping and the library work from. */
data class CleanTags(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val albumArtist: String? = null,
    val trackNumber: Int? = null,
    val discNumber: Int? = null,
    val releaseDate: ReleaseDate? = null,
    val genre: String? = null,
    val durationSeconds: Long? = null,
) {
    override fun toString(): String = "CleanTags(disc=$discNumber, track=$trackNumber)"

    companion object {
        private const val MILLIS_PER_SECOND = 1_000L

        fun from(raw: TrackTags?): CleanTags =
            if (raw == null) {
                CleanTags()
            } else {
                CleanTags(
                    title = TagText.clean(raw.title),
                    artist = TagText.clean(raw.artist),
                    album = TagText.clean(raw.album),
                    albumArtist = TagText.clean(raw.albumArtist),
                    trackNumber = TagValues.trackNumber(raw.trackNumber),
                    discNumber = TagValues.discNumber(raw.discNumber),
                    releaseDate = TagValues.releaseDate(raw.date),
                    genre = TagValues.genre(raw.genre),
                    durationSeconds =
                        raw.durationMillis?.takeIf { it > 0 }?.let { (it + MILLIS_PER_SECOND / 2) / MILLIS_PER_SECOND },
                )
            }
    }
}

/** What a Library card shows about an album (FR-020); the app words the placeholders. */
data class AlbumSummary(
    val trackCount: Int,
    /** Null for [ArtistKind.Various] and [ArtistKind.Unknown]: the app says "Various artists" or "Unknown artist". */
    val artist: String?,
    val artistKind: ArtistKind,
    val year: Int?,
    /** The album had no title tag: the app shows its own "Unknown album". */
    val titleMissing: Boolean,
    val skipped: Int,
    /** Music, rather than other audio such as a recitation or audiobook: the card's icon (FR-020a). */
    val isMusic: Boolean,
    /** The picture is the artist's photo, not a cover: shown whole, as cropping may cut the face (FR-014b). */
    val hasArtistPhoto: Boolean = false,
) {
    override fun toString(): String = "AlbumSummary(tracks=$trackCount, kind=$artistKind)"
}

/** An album for its screen (contracts/local-music-api.md). */
data class AlbumDetail(
    val itemId: String,
    /** Null: no title tag; the app shows "Unknown album". */
    val title: String?,
    val artist: String?,
    val artistKind: ArtistKind,
    val releaseDate: ReleaseDate?,
    val genre: String?,
    val skippedUnplayable: Int,
    val skippedUnreadable: Int,
    val keptPicturePath: String?,
    /** Set when the picture is the artist's photo, not the album's cover: who to credit (research R15). */
    val artistPhotoCredit: PictureCredit?,
    val folderAccess: FolderAccess,
    /** The track to carry on from, or null to start at the first. */
    val resumeTrackId: String?,
    val tracks: List<AlbumTrack>,
) {
    override fun toString(): String = "AlbumDetail(tracks=${tracks.size}, kind=$artistKind)"
}

/** A track on an album's screen; [folderRef] and [fileRef] are how the app reaches the file. */
data class AlbumTrack(
    val id: String,
    /** Null: no title tag; the app shows "Track n" or "Untitled track". */
    val title: String?,
    /** The track's own artist tag: on a compilation, not the album's. */
    val artist: String?,
    val discNumber: Int?,
    val trackNumber: Int?,
    val durationSeconds: Long?,
    val playable: Boolean,
    val skipReason: SkipReason?,
    val progressSeconds: Long,
    val folderRef: String,
    val fileRef: String,
) {
    override fun toString(): String = "AlbumTrack(#$trackNumber, playable=$playable)"
}
