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
import kotlinx.serialization.json.JsonPrimitive

/** A listed file and what the app read from it, ready to merge (research R3). */
internal data class ScannedFile(
    val listed: ListedFile,
    val read: ReadFile,
) {
    override fun toString(): String = "ScannedFile($read)"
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
        return listed
            .filter { file ->
                val row = known[file.fileRef]
                row == null || row.file_size != file.size || row.file_modified_at != file.modifiedAt
            }.map { it.fileRef }
    }

    /** Merges one batch: its files regrouped with the rest of their subfolders (research R2, R3). */
    fun merge(
        folderId: String,
        files: List<ScannedFile>,
        now: Long,
    ): MergeOutcome =
        db.transactionWithResult {
            val batch = files.associateBy { it.listed.fileRef }
            val dirs = files.map { dirOf(it.listed.sortPath) }.distinct()
            val existing =
                dirs.chunked(MUSIC_QUERY_CHUNK).flatMap { db.musicTrackQueries.inDirs(folderId, it).executeAsList() }
            val existingByRef = existing.associateBy { it.file_ref }
            val inputs =
                existing.filter { it.file_ref !in batch }.map(::inputOf) +
                    files.map { inputOf(folderId, it) }
            var added = 0
            var skipped = 0
            val touched = LinkedHashSet<String>()
            for (group in AlbumGrouping.group(inputs)) {
                val album =
                    db.musicAlbumQueries.byKey(group.key).executeAsOneOrNull()
                        ?: if (group.playableCount == 0) {
                            skipped += group.tracks.count { it.fileRef in batch }
                            continue
                        } else {
                            added++
                            createAlbum(group, now)
                        }
                touched += album.item_id
                for (track in group.tracks) {
                    val row = existingByRef[track.fileRef]
                    val scanned = batch[track.fileRef]
                    when {
                        scanned != null && row != null -> {
                            row.album_id.takeIf { it != album.item_id }?.let(touched::add)
                            updateFile(row.id, album.item_id, track, scanned, now)
                        }
                        scanned != null -> insertTrack(album.item_id, track, scanned, now)
                        row != null && row.album_id != album.item_id -> {
                            touched += row.album_id
                            db.musicTrackQueries.setAlbum(album.item_id, now, row.id)
                        }
                    }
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
        db.musicTrackQueries.setPlayed(
            progressSeconds = if (ended) 0 else atSeconds.coerceAtLeast(0),
            state = if (ended) MUSIC_PLAYED else MUSIC_IN_PROGRESS,
            playedAt = now,
            id = trackId,
        )
        db.musicAlbumQueries.setResume(trackId, now, track.album_id)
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
                db.contentItemQueries.markDeleted(now, now, itemId)
            } else {
                db.contentItemQueries.deleteById(itemId)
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
        if (offered.none { keepCover(album.item_id, it) }) return
        db.contentItemQueries.setMetadata(
            Metadata.with(metadata, mapOf(PICTURE_KEPT to JsonPrimitive(true))),
            now,
            album.item_id,
        )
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
                file_modified_at = scanned.listed.modifiedAt,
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
        const val MUSIC_PLAYED = "finished"

        /** content_item.title can't be empty: the apps show their own "Unknown album" (title_missing). */
        const val MUSIC_UNKNOWN_ALBUM_TITLE = "Unknown album"
        private const val PICTURE_KEPT = "picture_kept"

        /** Keeps each IN (…) list well under SQLite's bound-parameter limit. */
        private const val MUSIC_QUERY_CHUNK = 500

        /** The folder a file sits in, relative to the picked folder ("" at its top). */
        fun dirOf(sortPath: String): String = sortPath.substringBeforeLast('/', missingDelimiterValue = "")
    }
}
