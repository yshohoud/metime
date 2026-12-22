package app.metime.core.fixtures

import app.metime.core.library.LibraryConnection
import app.metime.core.library.model.Availability
import app.metime.core.library.model.ContentItem
import app.metime.core.library.model.EnrichmentStatus
import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.ItemState
import app.metime.core.library.model.Note
import app.metime.core.library.model.Playlist
import app.metime.core.library.model.PlaylistEntry
import app.metime.core.library.model.Validation
import app.metime.core.library.model.Visibility
import app.metime.core.library.model.toRow

/**
 * The debug and benchmark sample library (feature 002 research.md R12): every kind and known
 * source plus unknown ones, all progress states, notes, unavailable items, articles with word
 * counts, long, right-to-left and mixed-script titles, and items saved at the same moment. About a
 * third have pictures, as `metime-sample://<name>` addresses that debug builds resolve from bundled
 * files, so the sample never touches the network. Deterministic apart from [newestSavedAt].
 */
object SampleLibrary {
    /** Names of the bundled sample pictures (design/sample-pictures/<name>.jpg). */
    val pictureNames: List<String> = (1..24).map { "p" + it.toString().padStart(2, '0') }

    private class Kind(
        val kind: ItemKind,
        val sources: List<String>,
    )

    private val kinds =
        listOf(
            Kind(
                ItemKind.Video,
                listOf("youtube", "youtube", "tiktok", "instagram", "facebook", "x", "threads", "vimeo"),
            ),
            Kind(ItemKind.PodcastEpisode, listOf("podcast", "podcast", "spotify", "overcast")),
            Kind(ItemKind.Article, listOf("web", "web", "rss", "medium")),
            Kind(ItemKind.Link, listOf("web", "x", "threads")),
            Kind(ItemKind.LocalMedia, listOf("local_folder")),
        )

    private val titles =
        listOf(
            "How to brew pour-over coffee",
            "The quiet revolution in small-scale farming",
            "Ten minutes of rain on a tin roof",
            "Why cities are planting tiny forests",
            "A beginner's guide to bouldering",
            "The history of the humble pencil",
            "Morning stretches for people who sit all day",
            "What octopuses can teach us about intelligence",
            "Building a bookshelf from one sheet of plywood",
            "Episode 214: The economics of attention",
            "Street food tour: Hanoi after dark",
            "Learning to draw hands, the easy way",
            "Is cold-water swimming actually good for you?",
            "Notes on slowness",
            "The best hikes within an hour of the city",
            "Sourdough troubleshooting: dense crumb, flat loaves",
            "كيف تبدأ الزراعة المنزلية في مساحة صغيرة",
            "מדריך למתחילים לצילום בלילה",
            "Tokyo 散歩: a walk through Yanaka",
            "Live at the jazz café — full set",
            "Why we dream, according to neuroscience",
            "Repairing a bike puncture in five minutes",
            "The surprising science of naps",
            "A day in the life of a lighthouse keeper",
            "Holiday clip from the beach",
            "Interview: the designer behind the city's new signs and why typography matters more than you think " +
                "when you're lost, tired, carrying luggage and trying to find the right platform in a hurry",
            "Mixing scripts: café ☕ مقهى קפה カフェ",
            "Understanding compound interest with jelly beans",
            "Lo-fi beats to study to",
            "Field recording: dawn chorus in an old orchard",
        )

    /**
     * Fills an open, empty library with [items] items. A bulk fixture (thousands of items, for
     * performance checks and debug builds): rows are written directly, since saving each through
     * the app would be impractically slow.
     */
    fun populate(
        connection: LibraryConnection,
        items: Int,
        newestSavedAt: Long,
    ) {
        val db = connection.database
        db.transaction {
            val playlists =
                listOf(
                    Playlist(id(0, 3), "Weekend", 0, newestSavedAt, newestSavedAt),
                    Playlist(id(1, 3), "Commute", 1, newestSavedAt, newestSavedAt),
                    // Feature 006 (T062, SC-005): one long playlist, of the first 1,000 items.
                    Playlist(id(2, 3), "Everything", 2, newestSavedAt, newestSavedAt),
                ) +
                    // ...and enough small ones for 300 in the tab.
                    (3 until PLAYLISTS).map { n ->
                        Playlist(id(n, 3), "Playlist $n", n.toLong(), newestSavedAt - n * 60_000L, newestSavedAt)
                    }
            playlists.forEach { db.playlistQueries.insertPlaylist(it.toRow()) }
            var previousSavedAt = newestSavedAt
            for (n in 0 until items) {
                // Every 50th item is saved at the same moment as the one before it (FR-002 ties).
                val savedAt = if (n % 50 == 49) previousSavedAt else newestSavedAt - 120_000L - n * 9_000_000L
                previousSavedAt = savedAt
                val item = item(n, savedAt)
                db.contentItemQueries.insert(item.toRow())
                if (n % 11 == 0) {
                    db.noteQueries.insert(
                        Note(id(n, 2), item.id, "A thought about this one.", savedAt, savedAt).toRow(),
                    )
                }
                if (n < LONG_PLAYLIST) {
                    db.playlistQueries.insertEntry(
                        PlaylistEntry(Validation.newId(), playlists[2].id, item.id, null, n.toLong(), savedAt).toRow(),
                    )
                }
                if (n in 3 until PLAYLISTS) {
                    db.playlistQueries.insertEntry(
                        PlaylistEntry(Validation.newId(), playlists[n].id, item.id, null, 0, savedAt).toRow(),
                    )
                }
                if (n < 30) {
                    db.playlistQueries.insertEntry(
                        PlaylistEntry(
                            Validation.newId(),
                            playlists[n % 2].id,
                            item.id,
                            null,
                            (n / 2).toLong(),
                            savedAt,
                        ).toRow(),
                    )
                }
            }
        }
    }

    /** Playlists in the sample (feature 006, T062). */
    const val PLAYLISTS = 300

    /** Entries in the long playlist, inside the 5,000 limit even in the 10,000-item sample. */
    const val LONG_PLAYLIST = 1_000

    private fun item(
        n: Int,
        savedAt: Long,
    ): ContentItem {
        val kind = kindOf(n)
        val source = kind.sources[(n / kinds.size) % kind.sources.size]
        val duration = durationOf(kind.kind, n)
        val state = stateOf(n)
        val progress = if (state == ItemState.InProgress && duration != null) duration * ((n % 9) + 1) / 10 else 0
        val metadata =
            if (kind.kind == ItemKind.Article &&
                n % 4 != 0
            ) {
                """{"word_count":${300 + (n * 61) % 3_700}}"""
            } else {
                "{}"
            }
        val local = kind.kind == ItemKind.LocalMedia
        return ContentItem(
            id = id(n, 1),
            kind = kind.kind,
            source = source,
            url = if (local) null else "https://example.com/sample/$n",
            identityKey = if (local) null else "https://example.com/sample/$n",
            localRef = if (local) "sample-folder/clip-$n.mp4" else null,
            title = titles[n % titles.size],
            thumbnailUrl = if (n % 3 == 2) "metime-sample://${pictureNames[n % pictureNames.size]}" else null,
            durationSeconds = duration,
            state = state,
            progressSeconds = progress,
            availability = if (n % 97 == 5) Availability.Unavailable else Availability.Available,
            enrichmentStatus = EnrichmentStatus.Done,
            metadata = metadata,
            savedAt = savedAt,
            createdAt = savedAt,
            updatedAt = savedAt,
            // Schema v5: Facebook items carry each value, a newer one ("friends") and not known.
            visibility =
                if (source == "facebook") {
                    listOf(Visibility.Public, Visibility.Private, Visibility.from("friends"), null)[n % 4]
                } else {
                    null
                },
            embeddable = if (source == "facebook") listOf(true, false, null)[n % 3] else null,
        )
    }

    /** A few items are of a kind only a newer version knows. */
    private fun kindOf(n: Int): Kind =
        if (n > 0 &&
            n % 173 == 0
        ) {
            Kind(ItemKind.Unknown("hologram"), listOf("future"))
        } else {
            kinds[n % kinds.size]
        }

    private fun durationOf(
        kind: ItemKind,
        n: Int,
    ): Long? =
        when (kind) {
            ItemKind.Video -> 45L + (n * 37L) % 3_600
            ItemKind.PodcastEpisode -> 900L + (n * 113L) % 6_300
            ItemKind.LocalMedia -> 20L + (n * 53L) % 5_400
            is ItemKind.Unknown -> 300L
            else -> null
        }

    private fun stateOf(n: Int): ItemState =
        when {
            n % 7 == 0 -> ItemState.Finished
            n % 3 == 0 -> ItemState.InProgress
            else -> ItemState.Unplayed
        }

    private fun id(
        n: Int,
        salt: Int,
    ): String {
        val hex = (n.toLong() * 7919 + salt).toString(16).padStart(12, '0').takeLast(12)
        return "00000000-0000-4000-9${salt.toString(16).padStart(3, '0').takeLast(3)}-$hex"
    }
}
