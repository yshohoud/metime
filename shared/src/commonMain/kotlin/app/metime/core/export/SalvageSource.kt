// Cursor column indexes follow each query's column list.
@file:Suppress("MagicNumber")

package app.metime.core.export

import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.metime.core.library.LibraryConnection
import app.metime.core.library.TolerantReader
import app.metime.core.library.model.Validation
import app.metime.core.platform.Clock
import app.metime.core.shows.FeedContentSanitizer
import kotlinx.serialization.json.JsonElement
import kotlin.time.Duration.Companion.minutes

/**
 * Everything that can still be read from a damaged or unmigrated library copy (T096, FR-010),
 * including rows automatic repair skipped for failing validation, as long as the export schema
 * can hold them. Reads a working copy, so the source file itself is never opened.
 */
internal class SalvageSource(
    driver: SqlDriver,
    isCorruption: (Throwable) -> Boolean,
    clock: Clock,
) : ExportSource {
    // The real clock, so the time budget can actually run out (T147).
    private val reader = TolerantReader(driver, isCorruption, clock, deadline = clock.now() + BUDGET)
    private var skippedRows = 0
    private var readableTables = 0

    override val skipped: Int get() = skippedRows

    /** True when no table could be read at all: there is nothing to export. */
    val nothingReadable: Boolean get() = readableTables == 0

    // Drivers report damage with their own exception types; anything that isn't damage is rethrown.
    @Suppress("TooGenericExceptionCaught")
    override val schemaVersion: Long =
        try {
            LibraryConnection.schemaVersion(driver)
        } catch (e: RuntimeException) {
            if (!isCorruption(e)) throw e
            1
        }

    private val items: List<ItemDto>
    private val playlists: List<PlaylistDto>
    private val events: List<EventDto>
    private val settings: Map<String, JsonElement>

    init {
        val notes = mutableMapOf<String, MutableList<NoteDto>>()
        read("note", listOf("id", "item_id", "body", "created_at", "updated_at")) { c ->
            val id = c.uuid(0) ?: return@read null
            val itemId = c.uuid(1) ?: return@read null
            val body = c.getString(2)?.takeIf { Validation.codePoints(it) in 1..NOTE_MAX } ?: return@read null
            itemId to NoteDto(id, body, isoTime(c.getLong(3) ?: 0), isoTime(c.getLong(4) ?: 0))
        }.forEach { (itemId, note) -> notes.getOrPut(itemId) { mutableListOf() } += note }

        items =
            read("content_item", ITEM_COLUMNS) { c ->
                val id = c.uuid(0) ?: return@read null
                val title = c.getString(5)?.takeIf { Validation.codePoints(it) in 1..TITLE_MAX } ?: return@read null
                val duration = c.getLong(7)?.takeIf { it >= 0 }
                ItemDto(
                    id = id,
                    kind = c.getString(1) ?: "link",
                    source = c.getString(2) ?: "unknown",
                    // local_ref (column 4) is never read (FR-020).
                    url = c.getString(3)?.takeIf(Validation::isAllowedUrl),
                    title = title,
                    thumbnailUrl = c.getString(6)?.takeIf(Validation::isAllowedUrl),
                    durationSeconds = duration,
                    state = c.getString(8) ?: "unplayed",
                    progressSeconds = (c.getLong(9) ?: 0).coerceAtLeast(0),
                    availability = c.getString(10) ?: "available",
                    savedAt = isoTime(c.getLong(12) ?: 0),
                    createdAt = isoTime(c.getLong(13) ?: 0),
                    updatedAt = isoTime(c.getLong(14) ?: 0),
                    metadata = metadataObject(c.getString(11) ?: "{}"),
                    notes = emptyList(),
                )
            }.map { item -> item.copy(notes = notes[item.id].orEmpty()) }
                .let(::withShows)

        // Feature 006: an entry is a Library item or a show's episode (episode_id is NULL before v4).
        val entries =
            read("playlist_entry", listOf("playlist_id", "item_id", "position", "episode_id")) { c ->
                val playlist = c.uuid(0) ?: return@read null
                val position = c.getLong(2) ?: return@read null
                val entry =
                    c.uuid(1)?.let { PlaylistEntryDto(itemId = it) }
                        ?: c.uuid(3)?.let { PlaylistEntryDto(episodeId = it) }
                        ?: return@read null
                Triple(playlist, position, entry)
            }.groupBy({ it.first }) { it.second to it.third }
        playlists =
            read("playlist", listOf("id", "name", "sort_index", "created_at", "updated_at", "deleted_at")) { c ->
                val id = c.uuid(0) ?: return@read null
                // A deleted playlist (waiting out its Undo) isn't exported, as from a working library.
                if (c.getLong(5) != null) return@read null
                val ordered =
                    entries[id]
                        .orEmpty()
                        .sortedBy { it.first }
                        .map { it.second }
                        .distinct()
                val name =
                    c.getString(1)?.trim()?.takeIf { Validation.codePoints(it) in 1..NAME_MAX } ?: return@read null
                PlaylistDto(
                    id = id,
                    name = name,
                    sortIndex = c.getLong(2) ?: 0,
                    createdAt = isoTime(c.getLong(3) ?: 0),
                    updatedAt = isoTime(c.getLong(4) ?: 0),
                    itemIds = ordered.mapNotNull { it.itemId },
                    entries = ordered,
                )
            }.sortedBy { it.sortIndex }
        events =
            read(
                "engagement_event",
                listOf("id", "item_id", "type", "occurred_at", "duration_seconds", "is_estimated", "episode_id"),
            ) { c ->
                EventDto(
                    id = c.uuid(0) ?: return@read null,
                    itemId = c.uuid(1) ?: return@read null,
                    type = c.getString(2) ?: return@read null,
                    occurredAt = isoTime(c.getLong(3) ?: return@read null),
                    durationSeconds = c.getLong(4)?.takeIf { it >= 0 },
                    isEstimated = (c.getLong(5) ?: 0L) != 0L,
                    episodeId = c.uuid(6),
                )
            }
        settings =
            read("setting", listOf("key", "value")) { c ->
                val key = c.getString(0)?.takeIf { it.isNotEmpty() } ?: return@read null
                key to settingValue(c.getString(1) ?: return@read null)
            }.toMap()
    }

    /** Feature 005 (US1 review): shows get their feed and episodes, when those tables can be read. */
    private fun withShows(items: List<ItemDto>): List<ItemDto> {
        if (reader.hasTable("feed_show") != true) return items
        val shows = readShows()
        val episodes = if (reader.hasTable("feed_episode") == true) readEpisodes() else emptyMap()
        return items.map { item ->
            val show = shows[item.id] ?: return@map item
            val mine = episodes[item.id].orEmpty().sortedByDescending { it.first ?: Long.MIN_VALUE }.map { it.second }
            val privateFile = mine.any { e -> e.mediaUrl?.let(ExportShows::feedAddressMayBePrivate) == true }
            item.copy(
                show = show.copy(feedAddressMayBePrivate = show.feedAddressMayBePrivate || privateFile),
                episodes = mine,
            )
        }
    }

    private fun readShows(): Map<String, ShowDto> =
        read("feed_show", SHOW_COLUMNS) { c ->
            val id = c.uuid(0) ?: return@read null
            val feedUrl = c.getString(1) ?: return@read null
            id to
                ShowDto(
                    feedUrl = feedUrl,
                    type = c.getString(2) ?: "pending",
                    author = c.getString(3),
                    description = c.getString(4)?.let(FeedContentSanitizer::plainText)?.ifEmpty { null },
                    webUrl = c.getString(5),
                    lastCheckedAt = c.getLong(6)?.let(::isoTime),
                    feedAddressMayBePrivate = ExportShows.feedAddressMayBePrivate(feedUrl),
                )
        }.toMap()

    /** Episodes by show, each with its publication time for ordering. */
    private fun readEpisodes(): Map<String, List<Pair<Long?, EpisodeDto>>> =
        read("feed_episode", EPISODE_COLUMNS) { c ->
            val showId = c.uuid(1) ?: return@read null
            val title = c.getString(3)?.takeIf { Validation.codePoints(it) in 1..TITLE_MAX } ?: return@read null
            val state = c.getString(8) ?: "unplayed"
            val episode =
                EpisodeDto(
                    id = c.uuid(0) ?: return@read null,
                    key = c.getString(2) ?: return@read null,
                    title = title,
                    publishedAt = c.getLong(4)?.let(::isoTime),
                    durationSeconds = c.getLong(5)?.takeIf { it >= 0 },
                    mediaUrl = c.getString(6),
                    webUrl = c.getString(7),
                    state = state,
                    progressSeconds = (c.getLong(9) ?: 0).coerceAtLeast(0),
                    finished = state == "finished",
                    inFeed = (c.getLong(10) ?: 1L) != 0L,
                )
            Triple(showId, c.getLong(4), episode)
        }.groupBy({ it.first }) { it.second to it.third }

    override val itemCount: Int get() = items.size

    override fun itemPages(): Sequence<List<ItemDto>> = items.chunked(PAGE).asSequence()

    override fun playlists(): List<PlaylistDto> = playlists

    override fun eventPages(): Sequence<List<EventDto>> = events.chunked(PAGE).asSequence()

    override fun settings(): Map<String, JsonElement> = settings

    private fun <T : Any> read(
        table: String,
        columns: List<String>,
        row: (SqlCursor) -> T?,
    ): List<T> {
        val out = mutableListOf<T>()
        val result =
            reader.readTable(table, columns, row) { rows ->
                rows.filterNotNullTo(out)
                skippedRows += rows.count { it == null }
            }
        skippedRows += result.unreadableRows + result.unreadRows
        if (result.complete || out.isNotEmpty()) readableTables++
        return out
    }

    private fun SqlCursor.uuid(index: Int): String? = getString(index)?.takeIf { uuidPattern.matches(it) }

    private companion object {
        val BUDGET = 2.minutes
        const val PAGE = 500
        const val TITLE_MAX = 500
        const val NOTE_MAX = 20_000
        const val NAME_MAX = 100
        val uuidPattern = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
        val SHOW_COLUMNS =
            listOf("item_id", "feed_url", "show_type", "author", "description", "web_url", "last_checked_at")
        val EPISODE_COLUMNS =
            listOf(
                "id",
                "show_id",
                "episode_key",
                "title",
                "published_at",
                "duration_seconds",
                "media_url",
                "web_url",
                "state",
                "progress_seconds",
                "in_feed",
            )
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
                "metadata",
                "saved_at",
                "created_at",
                "updated_at",
            )
    }
}
