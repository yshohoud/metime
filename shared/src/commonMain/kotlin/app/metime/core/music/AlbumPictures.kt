package app.metime.core.music

import app.metime.core.lookup.Metadata
import app.metime.db.LibraryDatabase
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/** An album whose cover is looked up online, by the names its tags give (research R14). */
internal data class MusicCoverJob(
    val itemId: String,
    val title: String,
    val artist: String,
) {
    override fun toString(): String = "MusicCoverJob"
}

/** An album with no cover anywhere, whose artist's photo is looked up by [artist]'s name (research R15). */
internal data class ArtistPhotoJob(
    val itemId: String,
    val artist: String,
    /** The album's title and its songs': sent only when the name alone doesn't tell who it is. */
    val title: String,
    val songs: List<String>,
) {
    override fun toString(): String = "ArtistPhotoJob"
}

/**
 * What the Library remembers about albums' pictures, in their items' metadata (data-model.md): a
 * cover from the files or online (research R14), or the artist's photo with its credit (R15), and
 * what was looked up and not found. Runs on the library thread, like [MusicRepository].
 */
@Suppress("TooManyFunctions") // The covers' and photos' lookups share these records, in one owner.
internal class AlbumPictures(
    private val db: LibraryDatabase,
    /** The artist matching rules' version ([MusicArtistSearch.MUSIC_ARTIST_MATCHER_VERSION]). */
    private val photoMatcherVersion: Int,
) {
    /** A cover not found online is looked up again, and the artist's photo too when there's none. */
    fun askAgain(
        itemId: String,
        metadata: String,
        now: Long,
    ) {
        val meta = Metadata.read(metadata)
        if ((meta[MUSIC_COVER_LOOKUP] as? JsonPrimitive)?.contentOrNull != MUSIC_COVER_NONE) return
        val photoToo = if (photoCredit(metadata) == null) ARTIST_PHOTO_KEYS else emptySet()
        db.contentItemQueries.setMetadata(JsonObject(meta - COVER_LOOKUP_KEYS - photoToo).toString(), now, itemId)
    }

    /** Records a cover from the files, [side] pixels before it was reduced; it replaces an artist's photo. */
    fun coverFromFiles(
        itemId: String,
        metadata: String,
        side: Int,
        now: Long,
    ) {
        val updates =
            mapOf(
                PICTURE_KEPT to JsonPrimitive(true),
                MUSIC_COVER_SIDE to JsonPrimitive(side),
                // Names the picture's version: the card loads it instead of the photo.
                MUSIC_COVER_FOUND_AT to JsonPrimitive(now).takeIf { photoCredit(metadata) != null },
            )
        db.contentItemQueries.setMetadata(withoutPhoto(Metadata.with(metadata, updates)), now, itemId)
    }

    /**
     * Albums without any picture whose cover was looked up online and not found: their artist's photo
     * is looked up instead, once (research R15).
     */
    fun artistPhotoJobs(coverMatcherVersion: Int): List<ArtistPhotoJob> =
        db.musicAlbumQueries.coverCandidates().executeAsList().mapNotNull { row ->
            row.artist
                .takeIf { wantsArtistPhoto(row.metadata, coverMatcherVersion) }
                ?.let { ArtistPhotoJob(row.item_id, it, row.title, songs(row.item_id)) }
        }

    /** The album's song titles from its tags, in play order. */
    private fun songs(itemId: String): List<String> =
        db.musicTrackQueries
            .forScreen(itemId)
            .executeAsList()
            .mapNotNull { it.title }

    /** Checked again just before a photo is stored: the album may have gone, or got a cover, meanwhile. */
    fun stillWantsArtistPhoto(
        itemId: String,
        coverMatcherVersion: Int,
    ): Boolean =
        db.musicAlbumQueries
            .coverCandidateById(itemId)
            .executeAsOneOrNull()
            ?.let { wantsArtistPhoto(it.metadata, coverMatcherVersion) } == true

    /**
     * The cover wasn't found, and the photo not looked up by these rules yet. An older version's photo
     * counts as not looked up: it stays until the new answer, which may correct it.
     */
    private fun wantsArtistPhoto(
        metadata: String,
        coverMatcherVersion: Int,
    ): Boolean {
        val meta = Metadata.read(metadata)
        val coverNotFound = (meta[MUSIC_COVER_LOOKUP] as? JsonPrimitive)?.contentOrNull == MUSIC_COVER_NONE
        val asked = (meta[ARTIST_PHOTO_MATCHER] as? JsonPrimitive)?.intOrNull ?: 0
        return coverNotFound &&
            (!Metadata.isPictureKept(metadata) || photoCredit(metadata) != null) &&
            !wantsCover(metadata, coverMatcherVersion) &&
            asked < photoMatcherVersion
    }

    /**
     * Records the artist's photo stored as the album's picture with its [credit], or that none was
     * found. Returns whether an older version's photo must go: the new rules don't find it.
     */
    fun artistPhotoLookedUp(
        itemId: String,
        credit: PictureCredit?,
        now: Long,
    ): Boolean {
        val metadata =
            db.musicAlbumQueries
                .itemState(itemId)
                .executeAsOneOrNull()
                ?.metadata ?: return false
        val outdated = credit == null && photoCredit(metadata) != null
        val found =
            credit?.let {
                mapOf(
                    PICTURE_KEPT to JsonPrimitive(true),
                    MUSIC_COVER_FOUND_AT to JsonPrimitive(now),
                    ARTIST_PHOTO_AUTHOR to it.author?.let(::JsonPrimitive),
                    ARTIST_PHOTO_LICENSE to JsonPrimitive(it.license),
                    ARTIST_PHOTO_PAGE to JsonPrimitive(it.page),
                )
            }
        val updates = found.orEmpty() + (ARTIST_PHOTO_MATCHER to JsonPrimitive(photoMatcherVersion))
        val updated = Metadata.with(withoutPhoto(metadata), updates)
        db.contentItemQueries.setMetadata(
            if (outdated) JsonObject(Metadata.read(updated) - PICTURE_KEPT).toString() else updated,
            now,
            itemId,
        )
        return outdated
    }

    /** Wikimedia failed to serve the photo: tried on later runs, [MUSIC_COVER_TRIES] in all. */
    fun artistPhotoTryFailed(
        itemId: String,
        now: Long,
    ) = updateMetadata(itemId, now) { metadata ->
        val tries = ((Metadata.read(metadata)[ARTIST_PHOTO_ATTEMPTS] as? JsonPrimitive)?.intOrNull ?: 0) + 1
        val updates =
            if (tries < MUSIC_COVER_TRIES) {
                mapOf(ARTIST_PHOTO_ATTEMPTS to JsonPrimitive(tries))
            } else {
                // Given up, until the matching rules change; the count starts again then.
                mapOf(
                    ARTIST_PHOTO_ATTEMPTS to JsonPrimitive(0),
                    ARTIST_PHOTO_MATCHER to JsonPrimitive(photoMatcherVersion),
                )
            }
        Metadata.with(metadata, updates)
    }

    private fun updateMetadata(
        itemId: String,
        now: Long,
        change: (String) -> String,
    ) {
        val state = db.musicAlbumQueries.itemState(itemId).executeAsOneOrNull() ?: return
        db.contentItemQueries.setMetadata(change(state.metadata), now, itemId)
    }

    /** The credit of the artist's photo kept as the album's picture; null when it isn't one. */
    fun photoCredit(metadata: String): PictureCredit? {
        val meta = Metadata.read(metadata)
        val license = (meta[ARTIST_PHOTO_LICENSE] as? JsonPrimitive)?.contentOrNull
        val page = (meta[ARTIST_PHOTO_PAGE] as? JsonPrimitive)?.contentOrNull
        if (license == null || page == null || !Metadata.isPictureKept(metadata)) return null
        return PictureCredit((meta[ARTIST_PHOTO_AUTHOR] as? JsonPrimitive)?.contentOrNull, license, page)
    }

    /** [metadata] once a cover has taken the place of the artist's photo. */
    private fun withoutPhoto(metadata: String): String =
        JsonObject(Metadata.read(metadata) - ARTIST_PHOTO_KEYS).toString()

    /**
     * Albums whose cover is looked up online (research R14): not asked about before, and with no
     * cover from their files or one under [MUSIC_COVER_GOOD_SIDE] pixels (or of unknown size).
     */
    fun coverJobs(matcherVersion: Int): List<MusicCoverJob> =
        db.musicAlbumQueries.coverCandidates().executeAsList().mapNotNull { row ->
            row.artist
                .takeIf { wantsCover(row.metadata, matcherVersion) }
                ?.let { MusicCoverJob(row.item_id, row.title, it) }
        }

    /** Whether the album still wants a cover from online: in the Library, not looked up, none sharp. */
    fun stillWantsCover(
        itemId: String,
        matcherVersion: Int,
    ): Boolean =
        db.musicAlbumQueries
            .coverCandidateById(itemId)
            .executeAsOneOrNull()
            ?.let { wantsCover(it.metadata, matcherVersion) } == true

    /**
     * Not looked up yet, or not found by older matching rules than [matcherVersion] (a "none" kept
     * without a version counts as older); and no cover from the files, or only a small one.
     */
    private fun wantsCover(
        metadata: String,
        matcherVersion: Int,
    ): Boolean {
        val meta = Metadata.read(metadata)
        val side = (meta[MUSIC_COVER_SIDE] as? JsonPrimitive)?.intOrNull ?: 0
        val lookedUp =
            when ((meta[MUSIC_COVER_LOOKUP] as? JsonPrimitive)?.contentOrNull) {
                null -> false
                MUSIC_COVER_NONE -> ((meta[MUSIC_COVER_MATCHER] as? JsonPrimitive)?.intOrNull ?: 0) >= matcherVersion
                else -> true
            }
        return !lookedUp && (!Metadata.isPictureKept(metadata) || side < MUSIC_COVER_GOOD_SIDE)
    }

    /**
     * The Internet Archive failed to serve the album's picture: counted, and after
     * [MUSIC_COVER_TRIES] such runs the album counts as not found.
     */
    fun coverTryFailed(
        itemId: String,
        matcherVersion: Int,
        now: Long,
    ) {
        val metadata =
            db.musicAlbumQueries
                .itemState(itemId)
                .executeAsOneOrNull()
                ?.metadata ?: return
        val tries = ((Metadata.read(metadata)[MUSIC_COVER_ATTEMPTS] as? JsonPrimitive)?.intOrNull ?: 0) + 1
        if (tries >= MUSIC_COVER_TRIES) {
            coverLookedUp(itemId, foundSide = null, matcherVersion = matcherVersion, now = now)
        } else {
            db.contentItemQueries.setMetadata(
                Metadata.with(metadata, mapOf(MUSIC_COVER_ATTEMPTS to JsonPrimitive(tries))),
                now,
                itemId,
            )
        }
    }

    /**
     * Records what the lookup found: [foundSide] is the long side of the cover stored as the album's
     * picture, or null when none was. The time it was found names the picture's version, so the apps
     * load it again rather than show the one it replaced.
     */
    fun coverLookedUp(
        itemId: String,
        foundSide: Int?,
        matcherVersion: Int,
        now: Long,
    ) {
        val metadata =
            db.musicAlbumQueries
                .itemState(itemId)
                .executeAsOneOrNull()
                ?.metadata ?: return
        val updates =
            if (foundSide != null) {
                mapOf(
                    PICTURE_KEPT to JsonPrimitive(true),
                    MUSIC_COVER_LOOKUP to JsonPrimitive("found"),
                    MUSIC_COVER_SIDE to JsonPrimitive(foundSide),
                    MUSIC_COVER_FOUND_AT to JsonPrimitive(now),
                    MUSIC_COVER_ATTEMPTS to JsonPrimitive(0),
                )
            } else {
                mapOf(
                    MUSIC_COVER_LOOKUP to JsonPrimitive(MUSIC_COVER_NONE),
                    MUSIC_COVER_MATCHER to JsonPrimitive(matcherVersion),
                    MUSIC_COVER_ATTEMPTS to JsonPrimitive(0),
                )
            }
        val updated = Metadata.with(metadata, updates)
        db.contentItemQueries.setMetadata(if (foundSide != null) withoutPhoto(updated) else updated, now, itemId)
    }

    private companion object {
        private const val PICTURE_KEPT = "picture_kept"

        /** The kept cover's long side before it was reduced (0: unknown) (research R14). */
        private const val MUSIC_COVER_SIDE = "cover_side"

        /** "found" or "none": the album's cover was looked up online (research R14). */
        private const val MUSIC_COVER_LOOKUP = "cover_lookup"

        private const val MUSIC_COVER_NONE = "none"

        /** The matching rules' version a "none" was recorded by (MusicCoverSearch.MUSIC_COVER_MATCHER_VERSION). */
        private const val MUSIC_COVER_MATCHER = "cover_lookup_v"

        /** Runs in a row in which the Internet Archive failed to serve the album's picture. */
        private const val MUSIC_COVER_ATTEMPTS = "cover_attempts"

        /** Such runs before the album counts as not found (review M4). */
        private const val MUSIC_COVER_TRIES = 3

        /** When the cover was found online (ms); the picture's version for the apps (Metadata.coverVersion). */
        private const val MUSIC_COVER_FOUND_AT = "cover_found_at"

        private val COVER_LOOKUP_KEYS = setOf(MUSIC_COVER_LOOKUP, MUSIC_COVER_MATCHER, MUSIC_COVER_ATTEMPTS)

        /** The matching rules' version the artist's photo was last looked up by (research R15). */
        private const val ARTIST_PHOTO_MATCHER = "artist_photo_v"

        /** Runs in which Wikimedia failed to serve the photo. */
        private const val ARTIST_PHOTO_ATTEMPTS = "artist_photo_attempts"

        /** The credit of the artist's photo kept as the picture; set only while it is one. */
        private const val ARTIST_PHOTO_AUTHOR = "artist_photo_author"
        private const val ARTIST_PHOTO_LICENSE = "artist_photo_license"
        private const val ARTIST_PHOTO_PAGE = "artist_photo_page"
        private val ARTIST_PHOTO_KEYS =
            setOf(
                ARTIST_PHOTO_MATCHER,
                ARTIST_PHOTO_ATTEMPTS,
                ARTIST_PHOTO_AUTHOR,
                ARTIST_PHOTO_LICENSE,
                ARTIST_PHOTO_PAGE,
            )

        /** A cover from the files at least this sharp is kept; a smaller one is looked up online. */
        const val MUSIC_COVER_GOOD_SIDE = 1_000
    }
}
