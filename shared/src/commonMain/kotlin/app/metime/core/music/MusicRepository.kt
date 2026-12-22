package app.metime.core.music

import app.metime.core.library.LibraryConnection
import app.metime.core.library.model.ContentItem
import app.metime.core.library.model.EnrichmentStatus
import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.Validation
import app.metime.core.library.model.toRow
import app.metime.core.lookup.Metadata
import app.metime.db.Music_album
import app.metime.db.Music_folder
import app.metime.db.Music_track
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/** A listed file and what the app read from it, ready to merge (research R3). */
internal data class ScannedFile(
    val listed: ListedFile,
    val read: ReadFile,
) {
    override fun toString(): String = "ScannedFile($read)"
}

/** An album whose cover is looked up online, by the names its tags give (research R14). */
internal data class MusicCoverJob(
    val itemId: String,
    val title: String,
    val artist: String,
) {
    override fun toString(): String = "MusicCoverJob"
}

/** What a merge did, for the scan's summary (contracts/local-music-api.md ScanSummary). */
internal data class MergeOutcome(
    val albumsAdded: Int = 0,
    val albumsChanged: Int = 0,
    /** Files that can't play here and have no album to be counted on. */
    val skippedWithoutAlbum: Int = 0,
    val tracksRemoved: Int = 0,
)

/**
 * The music tables (data-model.md). Every write is one transaction; the rules come from
 * [AlbumGrouping]. Runs on the library thread.
 */
@Suppress("TooManyFunctions") // The music tables' SQL and the merge's steps, in one owner (data-model.md).
internal class MusicRepository(
    connection: LibraryConnection,
    /** Keeps [cover] as the album's picture; false when it can't be used. */
    private val keepCover: (itemId: String, cover: CoverCandidate) -> Boolean = { _, _ -> false },
    /** Removes the picture kept for an album MeTime removed. */
    private val dropCover: (itemId: String) -> Unit = {},
) {
    private val db = connection.database

    fun folderByRef(ref: String): Music_folder? = db.musicFolderQueries.byRef(ref).executeAsOneOrNull()

    fun folder(id: String): Music_folder? = db.musicFolderQueries.byId(id).executeAsOneOrNull()

    fun folders(): List<Music_folder> = db.musicFolderQueries.list().executeAsList()

    fun addFolder(
        ref: String,
        displayName: String?,
        now: Long,
    ): String {
        val id = Validation.newId()
        db.musicFolderQueries.insert(id, ref, TagText.clean(displayName), now, now)
        return id
    }

    /**
     * Picking [folderId] again: its albums deleted from the Library come back, removed ones may be
     * added, and its albums whose cover wasn't found online are looked up again (the user asking
     * again, constitution III "Album covers for local music").
     */
    fun bringBackAlbums(
        folderId: String,
        now: Long,
    ) = db.transaction {
        db.musicAlbumQueries.forgetAllRemoved()
        db.musicAlbumQueries.restoreDeletedInFolder(updatedAt = now, folderId = folderId)
        db.musicAlbumQueries.albumItemsInFolder(folderId).executeAsList().forEach { row ->
            val meta = Metadata.read(row.metadata)
            if ((meta[MUSIC_COVER_LOOKUP] as? JsonPrimitive)?.contentOrNull == MUSIC_COVER_NONE) {
                val cleared = meta - setOf(MUSIC_COVER_LOOKUP, MUSIC_COVER_MATCHER, MUSIC_COVER_ATTEMPTS)
                db.contentItemQueries.setMetadata(JsonObject(cleared).toString(), now, row.item_id)
            }
        }
    }

    fun setAccess(
        folderId: String,
        access: FolderAccess,
        now: Long,
    ) = db.musicFolderQueries.setAccess(access.raw, now, folderId)

    fun scanStarted(
        folderId: String,
        now: Long,
    ) = db.musicFolderQueries.scanStarted(now, folderId)

    fun scanFinished(
        folderId: String,
        now: Long,
    ) = db.musicFolderQueries.scanFinished(now, folderId)

    /** The listed files that must be read: new, or a different size or time from when last read. */
    fun needed(
        folderId: String,
        listed: Collection<ListedFile>,
    ): List<String> {
        val known =
            db.musicTrackQueries
                .filesInFolder(folderId)
                .executeAsList()
                .associateBy { it.file_ref }
        val elsewhere = refsElsewhere(folderId, listed.map { it.fileRef })
        return listed
            .filter { file ->
                val row = known[file.fileRef]
                file.fileRef !in elsewhere &&
                    (row == null || row.file_size != file.size || row.file_modified_at != file.modifiedAt)
            }.map { it.fileRef }
    }

    /** Which of [refs] are already in the Library through another folder (FR-005). */
    private fun refsElsewhere(
        folderId: String,
        refs: List<String>,
    ): Set<String> =
        refs
            .chunked(MUSIC_QUERY_CHUNK)
            .flatMap { db.musicTrackQueries.refsElsewhere(folderId, it).executeAsList() }
            .toSet()

    /** A read that failed (not a format that can't play here): the file's old tags are kept. */
    private fun ScannedFile.failed(): Boolean = read.tags == null && read.skip != SkipReason.CantPlayHere

    /** Merges one batch: its files regrouped with the rest of their subfolders (research R2, R3). */
    fun merge(
        folderId: String,
        files: List<ScannedFile>,
        now: Long,
    ): MergeOutcome =
        db.transactionWithResult {
            val existing = knownRows(folderId, files)
            val existingByRef = existing.associateBy { it.file_ref }
            // A known file that couldn't be read this time keeps what was read before (and is read again).
            val retry = files.filter { it.failed() && it.listed.fileRef in existingByRef }
            retry.forEach { db.musicTrackQueries.markReread(now, existingByRef.getValue(it.listed.fileRef).id) }
            val elsewhere = refsElsewhere(folderId, files.map { it.listed.fileRef })
            val batch =
                (files - retry.toSet())
                    .filter { it.listed.fileRef !in elsewhere }
                    .associateBy { it.listed.fileRef }
            val inputs =
                existing.filter { it.file_ref !in batch }.map(::inputOf) +
                    batch.values.map { inputOf(folderId, it) }
            var added = 0
            var skipped = 0
            val touched = LinkedHashSet<String>()
            for (group in AlbumGrouping.withStraysCounted(AlbumGrouping.group(inputs))) {
                val found = db.musicAlbumQueries.byKey(group.key).executeAsOneOrNull()
                val album =
                    when {
                        found != null -> found.also { restoreIfEmptied(it, now) }
                        group.playableCount == 0 || db.musicAlbumQueries.isRemoved(group.key).executeAsOne() -> {
                            skipped += group.tracks.count { it.fileRef in batch && !it.playable }
                            continue
                        }
                        else -> createAlbum(group, now).also { added++ }
                    }
                touched += album.item_id
                group.tracks.forEach {
                    place(
                        it,
                        album.item_id,
                        existingByRef[it.fileRef],
                        batch[it.fileRef],
                        touched,
                        now,
                    )
                }
                coverFor(album, group, batch, now)
            }
            val changed = touched.count { refresh(it, now) }
            MergeOutcome(
                albumsAdded = added,
                albumsChanged = (changed - added).coerceAtLeast(0),
                skippedWithoutAlbum = skipped,
            )
        }

    /** The rows a batch may touch: every track in its subfolders, and its own files wherever they were. */
    private fun knownRows(
        folderId: String,
        files: List<ScannedFile>,
    ): List<Music_track> {
        val dirs = files.map { dirOf(it.listed.sortPath) }.distinct()
        val inDirs =
            dirs
                .chunked(
                    MUSIC_QUERY_CHUNK,
                ).flatMap { db.musicTrackQueries.inDirs(folderId, it).executeAsList() }
        val moved =
            files.map { it.listed.fileRef }.chunked(MUSIC_QUERY_CHUNK).flatMap {
                db.musicTrackQueries.byRefs(folderId, it).executeAsList()
            }
        return (inDirs + moved).distinctBy { it.id }
    }

    /** Puts one track in [albumId]: a new file added, a re-read one updated, a regrouped one moved. */
    @Suppress("LongParameterList") // One track's place, from merge's loop.
    private fun place(
        track: GroupInput,
        albumId: String,
        row: Music_track?,
        scanned: ScannedFile?,
        touched: MutableSet<String>,
        now: Long,
    ) {
        when {
            scanned != null && row != null -> {
                row.album_id.takeIf { it != albumId }?.let(touched::add)
                updateFile(row.id, albumId, track, scanned, now)
            }
            scanned != null -> insertTrack(albumId, track, scanned, now)
            row != null && row.album_id != albumId -> {
                touched += row.album_id
                db.musicTrackQueries.setAlbum(albumId, now, row.id)
            }
        }
    }

    /** The album for its screen, or null when it isn't one (or was deleted). */
    fun album(
        itemId: String,
        picturePath: String?,
    ): AlbumDetail? {
        val album = db.musicAlbumQueries.byItem(itemId).executeAsOneOrNull() ?: return null
        val item = db.contentItemQueries.selectById(itemId).executeAsOneOrNull() ?: return null
        if (item.deleted_at != null) return null
        val tracks = db.musicTrackQueries.forScreen(itemId).executeAsList()
        return AlbumDetail(
            itemId = itemId,
            title = item.title.takeIf { album.title_missing == 0L },
            artist = album.artist,
            artistKind = ArtistKind.from(album.artist_kind),
            releaseDate = ReleaseDate.parse(album.release_date),
            genre = album.genre,
            skippedUnplayable = album.skipped_unplayable.toInt(),
            skippedUnreadable = album.skipped_unreadable.toInt(),
            keptPicturePath = picturePath?.takeIf { Metadata.isPictureKept(item.metadata) },
            // The worst of its folders' states: one card out of reach is enough to say so.
            folderAccess =
                tracks
                    .map { FolderAccess.from(it.access) }
                    .firstOrNull { it != FolderAccess.Ok } ?: FolderAccess.Ok,
            resumeTrackId = album.resume_track_id,
            tracks =
                tracks.map {
                    AlbumTrack(
                        id = it.id,
                        title = it.title,
                        discNumber = it.disc_number?.toInt(),
                        trackNumber = it.track_number?.toInt(),
                        durationSeconds = it.duration_seconds,
                        playable = it.playable == 1L,
                        skipReason = it.skip_reason?.let(SkipReason::from),
                        progressSeconds = it.progress_seconds,
                        folderRef = it.platform_ref,
                        fileRef = it.file_ref,
                    )
                },
        )
    }

    /**
     * What the player reported about a track: where it is, and that the album is being listened to.
     * The album is never marked finished by listening (FR-030); only the user does that.
     */
    fun played(
        trackId: String,
        atSeconds: Long,
        ended: Boolean,
        now: Long,
    ) = db.transaction {
        val track = db.musicTrackQueries.byId(trackId).executeAsOneOrNull() ?: return@transaction
        // Played to its end, a track stays in progress: only the user marks things finished (FR-032).
        db.musicTrackQueries.setPlayed(
            progressSeconds = if (ended) 0 else atSeconds.coerceAtLeast(0),
            state = MUSIC_IN_PROGRESS,
            playedAt = now,
            id = trackId,
        )
        // After the last track the album starts again from its first (FR-033).
        val atEnd = ended && db.musicTrackQueries.lastPlayable(track.album_id).executeAsOneOrNull() == trackId
        db.musicAlbumQueries.setResume(trackId.takeUnless { atEnd }, now, track.album_id)
        val item = db.contentItemQueries.selectById(track.album_id).executeAsOneOrNull() ?: return@transaction
        if (item.state == MUSIC_UNPLAYED) db.contentItemQueries.setState(MUSIC_IN_PROGRESS, now, item.id)
    }

    /** After a complete listing: the folder's tracks whose files have gone are removed (FR-040). */
    fun removeGone(
        folderId: String,
        listed: Set<String>,
        now: Long,
    ): MergeOutcome =
        db.transactionWithResult {
            val gone =
                db.musicTrackQueries
                    .filesInFolder(folderId)
                    .executeAsList()
                    .filter { it.file_ref !in listed }
            gone.map { it.id }.chunked(MUSIC_QUERY_CHUNK).forEach { db.musicTrackQueries.deleteByIds(it) }
            gone.map { it.album_id }.distinct().forEach { refresh(it, now) }
            MergeOutcome(tracksRemoved = gone.size)
        }

    /** An album MeTime put away when its files went comes back with them (US3); one the user deleted doesn't. */
    private fun restoreIfEmptied(
        album: Music_album,
        now: Long,
    ) {
        if (album.emptied_at == null) return
        db.contentItemQueries.restoreDeleted(null, now, album.item_id)
        db.musicAlbumQueries.setEmptied(null, now, album.item_id)
    }

    private fun createAlbum(
        group: GroupedAlbum,
        now: Long,
    ): Music_album {
        val item =
            Validation.validate(
                ContentItem(
                    id = Validation.newId(),
                    kind = ItemKind.Album,
                    source = MUSIC_SOURCE,
                    url = null,
                    localRef = MUSIC_LOCAL_REF_PREFIX + group.key,
                    title = group.title ?: MUSIC_UNKNOWN_ALBUM_TITLE,
                    thumbnailUrl = null,
                    durationSeconds = null,
                    enrichmentStatus = EnrichmentStatus.Done,
                    savedAt = now,
                    createdAt = now,
                    updatedAt = now,
                    identityKey = null,
                ),
            )
        db.contentItemQueries.insert(item.toRow())
        val album =
            Music_album(
                item_id = item.id,
                album_key = group.key,
                title_missing = 0,
                artist = null,
                artist_kind = ArtistKind.Unknown.raw,
                release_date = null,
                genre = null,
                track_count = 0,
                skipped_unplayable = 0,
                skipped_unreadable = 0,
                resume_track_id = null,
                created_at = now,
                updated_at = now,
                emptied_at = null,
            )
        db.musicAlbumQueries.insert(album)
        return album
    }

    /**
     * Works the album's details out again from all its tracks, or removes it when it has none left.
     * True when the album is still there.
     */
    private fun refresh(
        itemId: String,
        now: Long,
    ): Boolean {
        val album = db.musicAlbumQueries.byItem(itemId).executeAsOneOrNull() ?: return false
        val tracks = db.musicTrackQueries.forAlbum(itemId).executeAsList()
        if (tracks.isEmpty()) {
            if (db.musicAlbumQueries.hasHistory(itemId).executeAsOne()) {
                // Put away, not removed: it comes back with its files (US3).
                db.contentItemQueries.markDeleted(now, now, itemId)
                db.musicAlbumQueries.setEmptied(now, now, itemId)
            } else {
                db.contentItemQueries.deleteById(itemId)
                // MeTime removed it, not the user: it may be added again.
                db.musicAlbumQueries.forgetRemoved(album.album_key)
                dropCover(itemId)
            }
            return false
        }
        val grouped = AlbumGrouping.album(album.album_key, tracks.map(::inputOf))
        val playable = tracks.filter { it.playable == 1L }
        db.musicAlbumQueries.setDetails(
            titleMissing = if (grouped.title == null) 1L else 0L,
            artist = grouped.artist,
            artistKind = grouped.artistKind.raw,
            releaseDate = grouped.releaseDate?.iso,
            genre = grouped.genre,
            trackCount = playable.size.toLong(),
            skippedUnplayable = tracks.count { it.skip_reason == SkipReason.CantPlayHere.raw }.toLong(),
            skippedUnreadable = tracks.count { it.skip_reason == SkipReason.CantRead.raw }.toLong(),
            updatedAt = now,
            itemId = itemId,
        )
        val state = db.musicAlbumQueries.itemState(itemId).executeAsOne()
        db.musicAlbumQueries.setItemDetails(
            title = grouped.title ?: MUSIC_UNKNOWN_ALBUM_TITLE,
            durationSeconds = playable.mapNotNull { it.duration_seconds }.takeIf { it.isNotEmpty() }?.sum(),
            metadata = state.metadata,
            updatedAt = now,
            id = itemId,
        )
        return true
    }

    /** The album's cover (FR-012): the first one offered in play order, kept once. */
    private fun coverFor(
        album: Music_album,
        group: GroupedAlbum,
        batch: Map<String, ScannedFile>,
        now: Long,
    ) {
        val metadata =
            db.musicAlbumQueries
                .itemState(album.item_id)
                .executeAsOne()
                .metadata
        if (Metadata.isPictureKept(metadata)) return
        val offered = group.tracks.mapNotNull { batch[it.fileRef]?.read?.cover }
        val kept = offered.firstOrNull { keepCover(album.item_id, it) } ?: return
        db.contentItemQueries.setMetadata(
            Metadata.with(
                metadata,
                mapOf(
                    PICTURE_KEPT to JsonPrimitive(true),
                    MUSIC_COVER_SIDE to JsonPrimitive(kept.side),
                ),
            ),
            now,
            album.item_id,
        )
    }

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
        db.contentItemQueries.setMetadata(Metadata.with(metadata, updates), now, itemId)
    }

    private fun insertTrack(
        albumId: String,
        track: GroupInput,
        scanned: ScannedFile,
        now: Long,
    ) {
        val tags = track.tags
        db.musicTrackQueries.insert(
            Music_track(
                id = Validation.newId(),
                album_id = albumId,
                folder_id = track.folderId,
                file_ref = track.fileRef,
                sort_path = track.sortPath,
                file_size = scanned.listed.size.coerceAtLeast(0),
                file_modified_at = if (scanned.failed()) MUSIC_READ_AGAIN else scanned.listed.modifiedAt,
                title = tags.title,
                artist = tags.artist,
                album_title = tags.album,
                album_artist = tags.albumArtist,
                release_date = tags.releaseDate?.iso,
                genre = tags.genre,
                dir_ref = track.dirRef,
                disc_number = tags.discNumber?.toLong(),
                track_number = tags.trackNumber?.toLong(),
                duration_seconds = tags.durationSeconds,
                playable = if (track.playable) 1 else 0,
                skip_reason =
                    scanned.read.skip?.raw ?: if (scanned.read.tags ==
                        null
                    ) {
                        SkipReason.CantRead.raw
                    } else {
                        null
                    },
                state = MUSIC_UNPLAYED,
                progress_seconds = 0,
                last_played_at = null,
                created_at = now,
                updated_at = now,
            ),
        )
    }

    private fun updateFile(
        id: String,
        albumId: String,
        track: GroupInput,
        scanned: ScannedFile,
        now: Long,
    ) {
        val tags = track.tags
        db.musicTrackQueries.updateFile(
            albumId = albumId,
            sortPath = track.sortPath,
            fileSize = scanned.listed.size.coerceAtLeast(0),
            fileModifiedAt = scanned.listed.modifiedAt,
            title = tags.title,
            artist = tags.artist,
            albumTitle = tags.album,
            albumArtist = tags.albumArtist,
            releaseDate = tags.releaseDate?.iso,
            genre = tags.genre,
            dirRef = track.dirRef,
            discNumber = tags.discNumber?.toLong(),
            trackNumber = tags.trackNumber?.toLong(),
            durationSeconds = tags.durationSeconds,
            playable = if (track.playable) 1 else 0,
            skipReason = scanned.read.skip?.raw ?: if (scanned.read.tags == null) SkipReason.CantRead.raw else null,
            updatedAt = now,
            id = id,
        )
    }

    private fun inputOf(
        folderId: String,
        file: ScannedFile,
    ) = GroupInput(
        folderId = folderId,
        fileRef = file.listed.fileRef,
        dirRef = dirOf(file.listed.sortPath),
        sortPath = file.listed.sortPath,
        tags = CleanTags.from(file.read.tags),
        playable = file.read.playable && file.read.tags != null,
    )

    private fun inputOf(row: Music_track) =
        GroupInput(
            folderId = row.folder_id,
            fileRef = row.file_ref,
            dirRef = row.dir_ref,
            sortPath = row.sort_path,
            tags =
                CleanTags(
                    title = row.title,
                    artist = row.artist,
                    album = row.album_title,
                    albumArtist = row.album_artist,
                    trackNumber = row.track_number?.toInt(),
                    discNumber = row.disc_number?.toInt(),
                    releaseDate = ReleaseDate.parse(row.release_date),
                    genre = row.genre,
                    durationSeconds = row.duration_seconds,
                ),
            playable = row.playable == 1L,
        )

    companion object {
        const val MUSIC_SOURCE = "your_files"
        const val MUSIC_LOCAL_REF_PREFIX = "album:"
        const val MUSIC_UNPLAYED = "unplayed"
        const val MUSIC_IN_PROGRESS = "in_progress"

        /** content_item.title can't be empty: the apps show their own "Unknown album" (title_missing). */
        const val MUSIC_UNKNOWN_ALBUM_TITLE = "Unknown album"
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

        /** A cover from the files at least this sharp is kept; a smaller one is looked up online. */
        const val MUSIC_COVER_GOOD_SIDE = 1_000

        /** A file's time that matches no listing, so the file is read again (a failed read). */
        private const val MUSIC_READ_AGAIN = -1L

        /** Keeps each IN (…) list well under SQLite's bound-parameter limit. */
        private const val MUSIC_QUERY_CHUNK = 500

        /** The folder a file sits in, relative to the picked folder ("" at its top). */
        fun dirOf(sortPath: String): String = sortPath.substringBeforeLast('/', missingDelimiterValue = "")
    }
}
