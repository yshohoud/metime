@file:Suppress("MagicNumber") // Cursor column indexes match the column lists next to each reader.

package app.metime.core.library

import app.cash.sqldelight.db.SqlCursor
import app.metime.core.RecoveredKind
import app.metime.core.RecoveryReport
import app.metime.core.StartupProgress
import app.metime.core.TableCounts
import app.metime.core.library.model.Availability
import app.metime.core.library.model.ContentItem
import app.metime.core.library.model.DetailsLookup
import app.metime.core.library.model.EngagementEvent
import app.metime.core.library.model.EnrichmentStatus
import app.metime.core.library.model.EventType
import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.ItemState
import app.metime.core.library.model.LookupPurpose
import app.metime.core.library.model.Note
import app.metime.core.library.model.Playlist
import app.metime.core.library.model.PlaylistEntry
import app.metime.core.library.model.SharingBasis
import app.metime.core.library.model.Validation
import app.metime.core.library.model.ValidationException
import app.metime.core.library.model.Visibility
import app.metime.core.library.model.toRow
import app.metime.core.logging.coreLog
import app.metime.core.platform.PlatformServices
import app.metime.core.settings.SettingsRegistry
import app.metime.core.shows.ShowsRepository
import okio.Path
import kotlin.time.Duration.Companion.seconds

/**
 * Copies everything readable from a damaged library into a fresh one (research.md R4, T028).
 * Tables are copied in dependency order through the domain validators; rows that fail validation
 * or whose parent wasn't recovered are skipped and counted.
 */
class LibraryRepairer(
    private val platform: PlatformServices,
) {
    /** Repairs [source] (never modified: a working copy is read) into [target]. */
    fun repair(
        source: Path,
        target: LibraryConnection,
        onProgress: (StartupProgress) -> Unit,
    ): RecoveryReport {
        val started = platform.clock.now()
        val deadline = started + BUDGET
        onProgress(StartupProgress(0, null))
        val copy = workingCopy(source)
        val drivers = platform.databaseDrivers
        val counts = Counts()
        var timedOut = false
        try {
            val driver = openOrNull(copy) ?: return report(started, counts, false)
            try {
                val reader = TolerantReader(driver, drivers::isCorruption, platform.clock, deadline)
                Copier(
                    reader,
                    target,
                    counts,
                    drivers::isConstraintViolation,
                    onProgress,
                    platform.clock.now().toEpochMilliseconds(),
                ).copyAll()
                timedOut = reader.timedOut
            } finally {
                driver.close()
            }
        } finally {
            platform.locations.databaseFiles(copy).forEach { platform.fileSystem.delete(it, mustExist = false) }
        }
        coreLog.i {
            "Library repaired: recovered=${counts.recovered().total} " +
                "skipped=${counts.skipped().total} timedOut=$timedOut"
        }
        return report(started, counts, timedOut)
    }

    private fun report(
        at: kotlin.time.Instant,
        counts: Counts,
        timedOut: Boolean,
    ) = RecoveryReport(at, counts.recovered(), counts.skipped(), timedOut, counts.incomplete.toSet())

    /**
     * The schema version recorded in the damaged library, or null when it can't be read. Read from
     * a working copy, so [source] is never modified (T112).
     */
    fun peekSchemaVersion(source: Path): Long? {
        val copy = workingCopy(source)
        try {
            val driver = openOrNull(copy) ?: return null
            try {
                return readOrNull { LibraryConnection.schemaVersion(driver).takeIf { it > 0 } }
            } finally {
                driver.close()
            }
        } finally {
            platform.locations.databaseFiles(copy).forEach { platform.fileSystem.delete(it, mustExist = false) }
        }
    }

    /** Runs [block], turning SQLite corruption into null; everything else is rethrown. */
    @Suppress("TooGenericExceptionCaught") // Only corruption is handled; everything else is rethrown.
    private inline fun <R> readOrNull(block: () -> R?): R? =
        try {
            block()
        } catch (error: Exception) {
            if (platform.databaseDrivers.isCorruption(error)) null else throw error
        }

    private fun workingCopy(source: Path): Path {
        val fs = platform.fileSystem
        val locations = platform.locations
        fs.createDirectories(locations.workDir)
        val stamp = platform.clock.now().toEpochMilliseconds()
        var copy = locations.workDir / "repair-$stamp.db"
        var n = 1
        while (fs.exists(copy)) copy = locations.workDir / "repair-$stamp-${n++}.db"
        locations.databaseFiles(source).zip(locations.databaseFiles(copy)).forEach { (from, to) ->
            if (fs.exists(from)) fs.copy(from, to)
        }
        return copy
    }

    /** Opens the working copy, or returns null when SQLite can't read it at all. */
    private fun openOrNull(copy: Path): app.cash.sqldelight.db.SqlDriver? {
        val driver = readOrNull { platform.databaseDrivers.open(copy) } ?: return null
        // Touch the schema so an unreadable header fails here, not mid-copy.
        if (readOrNull { LibraryConnection.hasTable(driver, "content_item") } == null) {
            readOrNull { driver.close() }
            return null
        }
        return driver
    }

    private class Counts {
        val recovered = IntArray(TABLES)
        val skipped = IntArray(TABLES)
        val incomplete = mutableSetOf<RecoveredKind>()

        fun recovered() = toCounts(recovered)

        fun skipped() = toCounts(skipped)

        private fun toCounts(a: IntArray) =
            TableCounts(a[ITEMS], a[NOTES], a[PLAYLISTS], a[ENTRIES], a[EVENTS], a[SETTINGS], a[SHOWS], a[EPISODES])
    }

    private class Copier(
        private val reader: TolerantReader,
        private val target: LibraryConnection,
        private val counts: Counts,
        private val isConstraintViolation: (Throwable) -> Boolean,
        private val onProgress: (StartupProgress) -> Unit,
        private val now: Long,
    ) {
        private val db = target.database
        private val itemIds = HashSet<String>()

        /** Live items still waiting for their details (feature 003): their lookups are queued again. */
        private val waitingForDetails = mutableListOf<String>()
        private val playlistIds = HashSet<String>()
        private val showIds = HashSet<String>()
        private val episodeIds = HashSet<String>()
        private val folderIds = HashSet<String>()
        private val albumIds = HashSet<String>()
        private val trackIds = HashSet<String>()
        private var processed = 0
        private val estimate: Int? =
            listOf(
                "content_item",
                "note",
                "playlist",
                "playlist_entry",
                "engagement_event",
                "setting",
                "feed_show",
                "feed_episode",
                "music_folder",
                "music_album",
                "music_track",
            ).filter { reader.hasTable(it) != false }
                .map { reader.countRows(it) }
                .let { counts -> if (counts.all { it != null }) counts.sumOf { it!! } else null }

        fun copyAll() {
            copyItems()
            copyShows()
            copyEpisodes()
            copyMusic()
            copyNotes()
            copyPlaylists()
            copyEntries()
            copyEvents()
            copySettings()
            queueLookups()
        }

        /**
         * The lookup queue isn't copied: every live item still waiting for its details gets a fresh
         * lookup, due now, whatever damage the old queue had. A kept-picture download that was
         * waiting happens when the card is next shown (FR-015b).
         */
        private fun queueLookups() {
            db.transaction {
                waitingForDetails.forEach { itemId ->
                    val lookup = DetailsLookup(itemId, LookupPurpose.Details, 0, now, null, now, now)
                    db.detailsLookupQueries.insert(Validation.validate(lookup).toRow())
                }
            }
        }

        private fun copyItems() {
            // Live items must have distinct identity keys (content_item_identity_live); items marked
            // as deleted may share a key with a live one (feature 003, research.md R9).
            val liveKeys = HashSet<String>()
            val localRefs = HashSet<String>()
            copy(ITEMS, "content_item", ITEM_COLUMNS, ::readItem) { item ->
                val liveKey = item.identityKey.takeIf { item.deletedAt == null }
                val fresh =
                    item.id !in itemIds &&
                        (liveKey == null || liveKey !in liveKeys) &&
                        (item.localRef == null || item.localRef !in localRefs)
                if (fresh) {
                    db.contentItemQueries.insert(item.toRow())
                    itemIds += item.id
                    if (item.deletedAt == null && item.enrichmentStatus == EnrichmentStatus.Pending) {
                        waitingForDetails += item.id
                    }
                    liveKey?.let { liveKeys += it }
                    item.localRef?.let { localRefs += it }
                }
                fresh
            }
        }

        /**
         * Feature 005: a show's feed details, kept when its item was copied. A library from before
         * schema v3 has no such table: nothing to copy, nothing lost.
         */
        private fun copyShows() {
            if (reader.hasTable("feed_show") == false) return
            copy(SHOWS, "feed_show", SHOW_COLUMNS.map { it.name }, raw(SHOW_COLUMNS)) { row ->
                val itemId = row[0] as String
                // Marked copied only once the insert succeeded, so a rejected row doesn't block a valid duplicate.
                (itemId in itemIds && itemId !in showIds).also {
                    if (it) {
                        insertRaw("feed_show", SHOW_COLUMNS, row)
                        showIds += itemId
                    }
                }
            }
        }

        /** Episodes with their played state, kept when their show was; counts are worked out again. */
        private fun copyEpisodes() {
            if (reader.hasTable("feed_episode") == false) return
            val keys = HashSet<Pair<String, String>>()
            copy(EPISODES, "feed_episode", EPISODE_COLUMNS.map { it.name }, raw(EPISODE_COLUMNS)) { row ->
                val id = row[0] as String
                val showId = row[1] as String
                val key = showId to row[2] as String
                val ok = showId in showIds && id !in episodeIds && key !in keys
                if (ok) {
                    insertRaw("feed_episode", EPISODE_COLUMNS, row)
                    episodeIds += id
                    keys += key
                }
                ok
            }
            db.transaction { showIds.forEach { ShowsRepository(target).recount(it) } }
        }

        /**
         * Feature 007: picked folders, albums kept with their item, and tracks kept with their album and
         * folder, with their places. A library from before schema v6 has none of these tables.
         */
        private fun copyMusic() {
            if (reader.hasTable("music_folder") == false) return
            val refs = HashSet<String>()
            copy(FOLDERS, "music_folder", FOLDER_COLUMNS.map { it.name }, raw(FOLDER_COLUMNS)) { row ->
                val id = row[0] as String
                val ref = row[1] as String
                (id !in folderIds && ref !in refs).also {
                    if (it) {
                        insertRaw("music_folder", FOLDER_COLUMNS, row)
                        folderIds += id
                        refs += ref
                    }
                }
            }
            val keys = HashSet<String>()
            copy(ALBUMS, "music_album", ALBUM_COLUMNS.map { it.name }, raw(ALBUM_COLUMNS)) { row ->
                val itemId = row[0] as String
                val key = row[1] as String
                (itemId in itemIds && itemId !in albumIds && key !in keys).also {
                    if (it) {
                        insertRaw("music_album", ALBUM_COLUMNS, row)
                        albumIds += itemId
                        keys += key
                    }
                }
            }
            val files = HashSet<Pair<String, String>>()
            copy(TRACKS, "music_track", TRACK_COLUMNS.map { it.name }, raw(TRACK_COLUMNS)) { row ->
                val id = row[0] as String
                val file = row[2] as String to row[3] as String
                (row[1] in albumIds && row[2] in folderIds && id !in trackIds && file !in files).also {
                    if (it) {
                        insertRaw("music_track", TRACK_COLUMNS, row)
                        trackIds += id
                        files += file
                    }
                }
            }
        }

        private fun insertRaw(
            table: String,
            columns: List<RawColumn>,
            row: List<Any?>,
        ) {
            val sql = "INSERT INTO $table (${columns.joinToString {
                it.name
            }}) VALUES (${columns.joinToString { "?" }})"
            target.driver.execute(null, sql, columns.size) {
                row.forEachIndexed { i, value ->
                    if (columns[i].isLong) bindLong(i, value as Long?) else bindString(i, value as String?)
                }
            }
        }

        private fun copyNotes() {
            val noteIds = HashSet<String>()
            copy(NOTES, "note", NOTE_COLUMNS, ::readNote) { note ->
                (note.itemId in itemIds && noteIds.add(note.id)).also { if (it) db.noteQueries.insert(note.toRow()) }
            }
        }

        private fun copyPlaylists() {
            copy(PLAYLISTS, "playlist", PLAYLIST_COLUMNS, ::readPlaylist) { playlist ->
                playlistIds.add(playlist.id).also { if (it) db.playlistQueries.insertPlaylist(playlist.toRow()) }
            }
        }

        /**
         * Entries whose playlist and target were kept, once per playlist and target. Positions are
         * made dense again afterwards (feature 006 research R1), keeping the order they had.
         */
        private fun copyEntries() {
            val ids = HashSet<String>()
            val members = HashSet<Pair<String, String>>()
            val kept = HashMap<String, MutableList<Pair<Long, String>>>()
            copy(ENTRIES, "playlist_entry", ENTRY_COLUMNS, ::readEntry) { entry ->
                val target = entry.itemId ?: entry.episodeId!!
                val targetKept = entry.itemId?.let { it in itemIds } ?: (entry.episodeId in episodeIds)
                val ok =
                    entry.playlistId in playlistIds &&
                        targetKept &&
                        entry.id !in ids &&
                        (entry.playlistId to target) !in members
                if (ok) {
                    db.playlistQueries.insertEntry(entry.toRow())
                    ids += entry.id
                    members += entry.playlistId to target
                    kept.getOrPut(entry.playlistId) { mutableListOf() } += entry.position to entry.id
                }
                ok
            }
            db.transaction {
                kept.values.forEach { entries ->
                    entries.sortedWith(compareBy({ it.first }, { it.second })).forEachIndexed { index, (_, id) ->
                        db.playlistQueries.setPosition(index.toLong(), id)
                    }
                }
            }
        }

        private fun copyEvents() {
            val eventIds = HashSet<String>()
            copy(EVENTS, "engagement_event", EVENT_COLUMNS, ::readEvent) { event ->
                (event.itemId in itemIds && eventIds.add(event.id)).also {
                    // An event keeps its episode when the episode was copied (feature 005).
                    val kept =
                        event.copy(
                            episodeId = event.episodeId?.takeIf { id -> id in episodeIds },
                            // And its album track when that was copied (feature 007).
                            trackId = event.trackId?.takeIf { id -> id in trackIds },
                        )
                    if (it) db.engagementEventQueries.insert(kept.toRow())
                }
            }
        }

        private fun copySettings() {
            val keys = HashSet<String>()
            copy(SETTINGS, "setting", SETTING_COLUMNS, ::readSetting) { (key, value, updated) ->
                keys.add(key).also {
                    if (it) db.settingQueries.upsert(key, SettingsRegistry.sanitizeForRepair(key, value), updated)
                }
            }
        }

        /** Reads [table] and inserts each valid row with [insert], which returns false to skip it. */
        private fun <T : Any> copy(
            index: Int,
            table: String,
            columns: List<String>,
            read: (SqlCursor) -> T?,
            insert: (T) -> Boolean,
        ) {
            val result =
                reader.readTable(table, columns, read) { rows ->
                    db.transaction {
                        rows.forEach { row ->
                            if (row != null &&
                                insertOrSkip(row, insert)
                            ) {
                                counts.recovered[index]++
                            } else {
                                counts.skipped[index]++
                            }
                        }
                    }
                    processed += rows.size
                    onProgress(StartupProgress(processed, estimate))
                }
            // Rows that exist but couldn't be read, and rows left unread when the budget ran out
            // (research.md R4.6), are all counted as skipped.
            counts.skipped[index] += result.unreadableRows + result.unreadRows
            // A table that couldn't be read or counted lost an unknown number of rows (T133).
            if (!result.complete) kindOf(index)?.let { counts.incomplete += it }
        }

        /**
         * Inserts one row. A row the schema rejects (a constraint the validators don't model) is
         * skipped and counted rather than aborting the whole repair; any other error propagates.
         */
        @Suppress("TooGenericExceptionCaught") // Only constraint violations are handled; everything else is rethrown.
        private fun <T : Any> insertOrSkip(
            row: T,
            insert: (T) -> Boolean,
        ): Boolean =
            try {
                insert(row)
            } catch (error: Exception) {
                if (isConstraintViolation(error)) false else throw error
            }
    }

    private companion object {
        fun kindOf(table: Int): RecoveredKind? =
            when (table) {
                ITEMS -> RecoveredKind.ITEMS
                NOTES -> RecoveredKind.NOTES
                PLAYLISTS, ENTRIES -> RecoveredKind.PLAYLISTS
                EVENTS, EPISODES, TRACKS -> RecoveredKind.HISTORY
                SHOWS, ALBUMS -> RecoveredKind.ITEMS
                else -> null
            }

        val BUDGET = 30.seconds
        const val TABLES = 11
        const val ITEMS = 0
        const val NOTES = 1
        const val PLAYLISTS = 2
        const val ENTRIES = 3
        const val EVENTS = 4
        const val SETTINGS = 5
        const val SHOWS = 6
        const val EPISODES = 7
        const val FOLDERS = 8
        const val ALBUMS = 9
        const val TRACKS = 10

        val ITEM_COLUMNS =
            listOf(
                "id",
                "kind",
                "source",
                "url",
                "local_ref",
                "title",
                "thumbnail_url",
                "duration_seconds",
                "state",
                "progress_seconds",
                "availability",
                "enrichment_status",
                "metadata",
                "saved_at",
                "created_at",
                "updated_at",
                // Schema v2 (feature 003); read as NULL from an older file.
                "deleted_at",
                "identity_key",
                "shared_text",
                "shared_from_app",
                "shared_from_basis",
                // Schema v5; read as NULL from an older file.
                "visibility",
                "embeddable",
            )
        val NOTE_COLUMNS = listOf("id", "item_id", "body", "created_at", "updated_at")
        val PLAYLIST_COLUMNS =
            listOf(
                "id",
                "name",
                "sort_index",
                "created_at",
                "updated_at",
                // Schema v4 (feature 006); read as NULL from an older file.
                "deleted_at",
                "resume_entry_id",
                "play_from_start",
            )

        // id and episode_id are schema v4's (feature 006); an older file's entries get a new id.
        val ENTRY_COLUMNS = listOf("playlist_id", "item_id", "position", "added_at", "id", "episode_id")
        val EVENT_COLUMNS =
            listOf(
                "id",
                "item_id",
                "type",
                "occurred_at",
                "duration_seconds",
                "is_estimated",
                "created_at",
                "episode_id",
                // Schema v6 (feature 007); read as NULL from an older file.
                "track_id",
            )
        val SETTING_COLUMNS = listOf("key", "value", "updated_at")

        /** A column copied as it is (feature 005's tables): text or a number, and whether it may be null. */
        class RawColumn(
            val name: String,
            val isLong: Boolean = false,
            val required: Boolean = false,
        )

        /**
         * Reads a row of [columns] as values, or null (skip) when a required one is missing. Feed rows
         * are validated when they're read from the feed (data-model.md "Validation"); the schema's
         * checks catch anything damaged into an impossible value, and such a row is skipped.
         */
        fun raw(columns: List<RawColumn>): (SqlCursor) -> List<Any?>? =
            { c ->
                val row = columns.mapIndexed { i, column -> if (column.isLong) c.getLong(i) else c.getString(i) }
                row.takeIf { columns.indices.all { i -> !columns[i].required || row[i] != null } }
            }

        val FOLDER_COLUMNS =
            listOf(
                RawColumn("id", required = true),
                RawColumn("platform_ref", required = true),
                RawColumn("display_name"),
                RawColumn("access", required = true),
                RawColumn("last_scan_started_at", isLong = true),
                RawColumn("last_scan_finished_at", isLong = true),
                RawColumn("created_at", isLong = true, required = true),
                RawColumn("updated_at", isLong = true, required = true),
            )

        val ALBUM_COLUMNS =
            listOf(
                RawColumn("item_id", required = true),
                RawColumn("album_key", required = true),
                RawColumn("title_missing", isLong = true, required = true),
                RawColumn("artist"),
                RawColumn("artist_kind", required = true),
                RawColumn("release_date"),
                RawColumn("genre"),
                RawColumn("track_count", isLong = true, required = true),
                RawColumn("skipped_unplayable", isLong = true, required = true),
                RawColumn("skipped_unreadable", isLong = true, required = true),
                RawColumn("resume_track_id"),
                RawColumn("created_at", isLong = true, required = true),
                RawColumn("updated_at", isLong = true, required = true),
            )

        val TRACK_COLUMNS =
            listOf(
                RawColumn("id", required = true),
                RawColumn("album_id", required = true),
                RawColumn("folder_id", required = true),
                RawColumn("file_ref", required = true),
                RawColumn("sort_path", required = true),
                RawColumn("file_size", isLong = true, required = true),
                RawColumn("file_modified_at", isLong = true, required = true),
                RawColumn("title"),
                RawColumn("artist"),
                RawColumn("album_title"),
                RawColumn("album_artist"),
                RawColumn("release_date"),
                RawColumn("genre"),
                RawColumn("dir_ref", required = true),
                RawColumn("disc_number", isLong = true),
                RawColumn("track_number", isLong = true),
                RawColumn("duration_seconds", isLong = true),
                RawColumn("playable", isLong = true, required = true),
                RawColumn("skip_reason"),
                RawColumn("state", required = true),
                RawColumn("progress_seconds", isLong = true, required = true),
                RawColumn("last_played_at", isLong = true),
                RawColumn("created_at", isLong = true, required = true),
                RawColumn("updated_at", isLong = true, required = true),
            )

        val SHOW_COLUMNS =
            listOf(
                RawColumn("item_id", required = true),
                RawColumn("show_type", required = true),
                RawColumn("feed_url", required = true),
                RawColumn("pending_lookup"),
                RawColumn("author"),
                RawColumn("description"),
                RawColumn("web_url"),
                RawColumn("artwork_url"),
                RawColumn("etag"),
                RawColumn("last_modified"),
                RawColumn("last_checked_at", isLong = true),
                RawColumn("last_success_at", isLong = true),
                RawColumn("last_outcome"),
                RawColumn("needs_sign_in", isLong = true, required = true),
                RawColumn("has_credentials", isLong = true, required = true),
                RawColumn("episode_count", isLong = true, required = true),
                RawColumn("new_count", isLong = true, required = true),
                RawColumn("first_filled", isLong = true, required = true),
                RawColumn("older_not_kept", isLong = true, required = true),
                RawColumn("created_at", isLong = true, required = true),
                RawColumn("updated_at", isLong = true, required = true),
            )

        val EPISODE_COLUMNS =
            listOf(
                RawColumn("id", required = true),
                RawColumn("show_id", required = true),
                RawColumn("episode_key", required = true),
                RawColumn("title", required = true),
                RawColumn("summary"),
                RawColumn("content"),
                RawColumn("content_hash"),
                RawColumn("content_is_full", isLong = true, required = true),
                RawColumn("published_at", isLong = true),
                RawColumn("feed_order", isLong = true, required = true),
                RawColumn("duration_seconds", isLong = true),
                RawColumn("media_url"),
                RawColumn("media_type"),
                RawColumn("media_mime"),
                RawColumn("web_url"),
                RawColumn("artwork_url"),
                RawColumn("state", required = true),
                RawColumn("progress_seconds", isLong = true, required = true),
                RawColumn("is_new", isLong = true, required = true),
                RawColumn("in_feed", isLong = true, required = true),
                RawColumn("first_seen_at", isLong = true, required = true),
                RawColumn("updated_at", isLong = true, required = true),
            )

        /** Returns null (skip) when a row can't form a valid domain object. */
        inline fun <T> valid(block: () -> T?): T? =
            try {
                block()
            } catch (_: ValidationException) {
                null
            }

        fun readItem(c: SqlCursor): ContentItem? =
            valid {
                Validation.validate(
                    ContentItem(
                        id = c.getString(0) ?: return null,
                        kind = ItemKind.from(c.getString(1) ?: return null),
                        source = c.getString(2) ?: return null,
                        url = c.getString(3),
                        localRef = c.getString(4),
                        title = c.getString(5) ?: return null,
                        thumbnailUrl = c.getString(6),
                        durationSeconds = c.getLong(7),
                        state = ItemState.from(c.getString(8) ?: ItemState.Unplayed.raw),
                        progressSeconds = c.getLong(9) ?: 0,
                        availability = Availability.from(c.getString(10) ?: Availability.Available.raw),
                        enrichmentStatus = EnrichmentStatus.from(c.getString(11) ?: EnrichmentStatus.Pending.raw),
                        metadata = c.getString(12) ?: "{}",
                        savedAt = c.getLong(13) ?: return null,
                        createdAt = c.getLong(14) ?: return null,
                        updatedAt = c.getLong(15) ?: return null,
                        deletedAt = c.getLong(16),
                        // A library from before v2 has no key yet: start from the URL, as 1.sqm does.
                        identityKey = c.getString(17) ?: c.getString(3),
                        sharedText = c.getString(18),
                        sharedFromApp = c.getString(19),
                        sharedFromBasis = c.getString(20)?.let(SharingBasis::from),
                        visibility = visibilityAt(c, 21),
                        embeddable = flagAt(c, 22),
                    ),
                )
            }

        private fun visibilityAt(
            c: SqlCursor,
            index: Int,
        ): Visibility? = c.getString(index)?.let(Visibility::from)

        /** A nullable 0/1 column as a Boolean. */
        private fun flagAt(
            c: SqlCursor,
            index: Int,
        ): Boolean? = c.getLong(index)?.let { it != 0L }

        fun readNote(c: SqlCursor): Note? =
            valid {
                Validation.validate(
                    Note(
                        id = c.getString(0) ?: return null,
                        itemId = c.getString(1) ?: return null,
                        body = c.getString(2) ?: return null,
                        createdAt = c.getLong(3) ?: return null,
                        updatedAt = c.getLong(4) ?: return null,
                    ),
                )
            }

        fun readPlaylist(c: SqlCursor): Playlist? =
            valid {
                Validation.validate(
                    Playlist(
                        id = c.getString(0) ?: return null,
                        name = c.getString(1) ?: return null,
                        sortIndex = c.getLong(2) ?: return null,
                        createdAt = c.getLong(3) ?: return null,
                        updatedAt = c.getLong(4) ?: return null,
                        deletedAt = c.getLong(5),
                        resumeEntryId = c.getString(6)?.takeIf(Validation::isId),
                        playFromStart = c.getLong(7) == 1L,
                    ),
                )
            }

        fun readEntry(c: SqlCursor): PlaylistEntry? =
            valid {
                Validation.validate(
                    PlaylistEntry(
                        id = c.getString(4) ?: Validation.newId(),
                        playlistId = c.getString(0) ?: return null,
                        itemId = c.getString(1),
                        episodeId = c.getString(5),
                        position = c.getLong(2) ?: return null,
                        addedAt = c.getLong(3) ?: return null,
                    ),
                )
            }

        fun readEvent(c: SqlCursor): EngagementEvent? =
            valid {
                Validation.validate(
                    EngagementEvent(
                        id = c.getString(0) ?: return null,
                        itemId = c.getString(1) ?: return null,
                        type = EventType.from(c.getString(2) ?: return null),
                        occurredAt = c.getLong(3) ?: return null,
                        durationSeconds = c.getLong(4),
                        isEstimated = (c.getLong(5) ?: 0L) != 0L,
                        createdAt = c.getLong(6) ?: return null,
                        episodeId = c.getString(7),
                        trackId = c.getString(8),
                    ),
                )
            }

        fun readSetting(c: SqlCursor): Triple<String, String, Long>? {
            val key = c.getString(0)?.takeIf { it.isNotEmpty() }
            val value = c.getString(1)
            return if (key == null || value == null) null else Triple(key, value, c.getLong(2) ?: 0L)
        }
    }
}
