@file:Suppress("MagicNumber") // Cursor column indexes match the column lists next to each reader.

package app.metime.core.library

import app.cash.sqldelight.db.SqlCursor
import app.metime.core.RecoveryReport
import app.metime.core.StartupProgress
import app.metime.core.TableCounts
import app.metime.core.library.model.Availability
import app.metime.core.library.model.ContentItem
import app.metime.core.library.model.EngagementEvent
import app.metime.core.library.model.EnrichmentStatus
import app.metime.core.library.model.EventType
import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.ItemState
import app.metime.core.library.model.Note
import app.metime.core.library.model.Playlist
import app.metime.core.library.model.PlaylistEntry
import app.metime.core.library.model.Validation
import app.metime.core.library.model.ValidationException
import app.metime.core.library.model.toRow
import app.metime.core.logging.coreLog
import app.metime.core.platform.PlatformServices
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
                Copier(reader, target, counts, onProgress).copyAll()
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
    ) = RecoveryReport(at, counts.recovered(), counts.skipped(), timedOut)

    private fun workingCopy(source: Path): Path {
        val fs = platform.fileSystem
        val locations = platform.locations
        fs.createDirectories(locations.workDir)
        val copy = locations.workDir / "repair-${platform.clock.now().toEpochMilliseconds()}.db"
        locations.databaseFiles(source).zip(locations.databaseFiles(copy)).forEach { (from, to) ->
            if (fs.exists(from)) fs.copy(from, to)
        }
        return copy
    }

    /** Opens the working copy, or returns null when SQLite can't read it at all. */
    @Suppress("TooGenericExceptionCaught") // Only corruption is handled; everything else is rethrown.
    private fun openOrNull(copy: Path) =
        try {
            platform.databaseDrivers.open(copy).also { driver ->
                // Touch the schema so an unreadable header fails here, not mid-copy.
                LibraryConnection.hasTable(driver, "content_item")
            }
        } catch (error: Exception) {
            if (platform.databaseDrivers.isCorruption(error)) null else throw error
        }

    private class Counts {
        val recovered = IntArray(TABLES)
        val skipped = IntArray(TABLES)

        fun recovered() = toCounts(recovered)

        fun skipped() = toCounts(skipped)

        private fun toCounts(a: IntArray) =
            TableCounts(a[ITEMS], a[NOTES], a[PLAYLISTS], a[ENTRIES], a[EVENTS], a[SETTINGS])
    }

    private class Copier(
        private val reader: TolerantReader,
        private val target: LibraryConnection,
        private val counts: Counts,
        private val onProgress: (StartupProgress) -> Unit,
    ) {
        private val db = target.database
        private val itemIds = HashSet<String>()
        private val playlistIds = HashSet<String>()
        private var processed = 0
        private val estimate: Int? =
            listOf("content_item", "note", "playlist", "playlist_entry", "engagement_event", "setting")
                .map { reader.countRows(it) }
                .let { counts -> if (counts.all { it != null }) counts.sumOf { it!! } else null }

        fun copyAll() {
            copyItems()
            copyNotes()
            copyPlaylists()
            copyEntries()
            copyEvents()
            copySettings()
        }

        private fun copyItems() {
            val urls = HashSet<String>()
            val localRefs = HashSet<String>()
            copy(ITEMS, "content_item", ITEM_COLUMNS, ::readItem) { item ->
                val fresh =
                    item.id !in itemIds &&
                        (item.url == null || item.url !in urls) &&
                        (item.localRef == null || item.localRef !in localRefs)
                if (fresh) {
                    db.contentItemQueries.insert(item.toRow())
                    itemIds += item.id
                    item.url?.let { urls += it }
                    item.localRef?.let { localRefs += it }
                }
                fresh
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

        private fun copyEntries() {
            val members = HashSet<Pair<String, String>>()
            val positions = HashSet<Pair<String, Long>>()
            copy(ENTRIES, "playlist_entry", ENTRY_COLUMNS, ::readEntry) { entry ->
                val ok =
                    entry.playlistId in playlistIds &&
                        entry.itemId in itemIds &&
                        (entry.playlistId to entry.itemId) !in members &&
                        (entry.playlistId to entry.position) !in positions
                if (ok) {
                    db.playlistQueries.insertEntry(entry.toRow())
                    members += entry.playlistId to entry.itemId
                    positions += entry.playlistId to entry.position
                }
                ok
            }
        }

        private fun copyEvents() {
            val eventIds = HashSet<String>()
            copy(EVENTS, "engagement_event", EVENT_COLUMNS, ::readEvent) { event ->
                (event.itemId in itemIds && eventIds.add(event.id)).also {
                    if (it) db.engagementEventQueries.insert(event.toRow())
                }
            }
        }

        private fun copySettings() {
            val keys = HashSet<String>()
            copy(SETTINGS, "setting", SETTING_COLUMNS, ::readSetting) { (key, value, updated) ->
                keys.add(key).also { if (it) db.settingQueries.upsert(key, value, updated) }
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
                            if (row != null && insert(row)) counts.recovered[index]++ else counts.skipped[index]++
                        }
                    }
                    processed += rows.size
                    onProgress(StartupProgress(processed, estimate))
                }
            counts.skipped[index] += result.unreadableRows
        }
    }

    private companion object {
        val BUDGET = 30.seconds
        const val TABLES = 6
        const val ITEMS = 0
        const val NOTES = 1
        const val PLAYLISTS = 2
        const val ENTRIES = 3
        const val EVENTS = 4
        const val SETTINGS = 5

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
            )
        val NOTE_COLUMNS = listOf("id", "item_id", "body", "created_at", "updated_at")
        val PLAYLIST_COLUMNS = listOf("id", "name", "sort_index", "created_at", "updated_at")
        val ENTRY_COLUMNS = listOf("playlist_id", "item_id", "position", "added_at")
        val EVENT_COLUMNS =
            listOf("id", "item_id", "type", "occurred_at", "duration_seconds", "is_estimated", "created_at")
        val SETTING_COLUMNS = listOf("key", "value", "updated_at")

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
                    ),
                )
            }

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
                    ),
                )
            }

        fun readEntry(c: SqlCursor): PlaylistEntry? =
            valid {
                Validation.validate(
                    PlaylistEntry(
                        playlistId = c.getString(0) ?: return null,
                        itemId = c.getString(1) ?: return null,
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
