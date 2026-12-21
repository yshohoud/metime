package app.metime.core.music

/**
 * A file to group: where it is (opaque to the core) and its cleaned tags. [dirRef] and [sortPath]
 * are relative to the picked folder; they group untagged files and order unnumbered ones, and are
 * never shown or used as a name (FR-010).
 */
data class GroupInput(
    val folderId: String,
    val fileRef: String,
    val dirRef: String,
    val sortPath: String,
    val tags: CleanTags,
    val playable: Boolean,
) {
    val title: String? get() = tags.title

    override fun toString(): String = "GroupInput(playable=$playable, $tags)"
}

/** An album as the tags describe it (research R2). Null names are shown as placeholders (FR-014). */
data class GroupedAlbum(
    /** Stable across scans and spellings: finds the album again (data-model.md music_album.album_key). */
    val key: String,
    val title: String?,
    val artist: String?,
    val artistKind: ArtistKind,
    val releaseDate: ReleaseDate?,
    val genre: String?,
    /** In play order: disc, number, then unnumbered ones by path (research R2). */
    val tracks: List<GroupInput>,
) {
    val playableCount: Int get() = tracks.count { it.playable }

    override fun toString(): String = "GroupedAlbum(${tracks.size} tracks, $artistKind)"
}

/**
 * Groups files into albums by their tags only (FR-010, research R2):
 * - with an album artist: by album and album artist, across folders;
 * - without one: by album within each folder, then like the above when every track there has the
 *   same artist, else "Various artists" for that folder's tracks;
 * - with no album tag: one "Unknown album" per folder the files sit in.
 */
object AlbumGrouping {
    fun group(files: List<GroupInput>): List<GroupedAlbum> {
        val byKey = LinkedHashMap<String, MutableList<GroupInput>>()
        val withoutAlbumArtist = LinkedHashMap<String, MutableList<GroupInput>>()
        for (file in files) {
            val album = file.tags.album
            val albumArtist = file.tags.albumArtist
            when {
                album == null -> byKey.add(key(UNTAGGED, file.folderId, file.dirRef), file)
                albumArtist != null -> byKey.add(key(TAGGED, norm(album), norm(albumArtist)), file)
                else -> withoutAlbumArtist.add(key(file.folderId, file.dirRef, norm(album)), file)
            }
        }
        for (tracks in withoutAlbumArtist.values) {
            val first = tracks.first()
            val album = norm(first.tags.album!!)
            val artists = tracks.mapNotNull { it.tags.artist?.let(::norm) }.toSet()
            val key =
                when (artists.size) {
                    1 -> key(TAGGED, album, artists.single())
                    0 -> key(NO_ARTIST, first.folderId, first.dirRef, album)
                    else -> key(VARIOUS, first.folderId, first.dirRef, album)
                }
            tracks.forEach { byKey.add(key, it) }
        }
        return byKey.map { (key, tracks) -> album(key, tracks) }
    }

    /**
     * Files that can't play here and have no tags of their own (a WMA beside MP3s) are counted on the
     * one album in their folder, when there is exactly one, so it can say what it skipped (FR-044).
     */
    fun withStraysCounted(groups: List<GroupedAlbum>): List<GroupedAlbum> {
        val strays = groups.filter { group -> group.playableCount == 0 && group.tracks.all { it.tags.album == null } }
        if (strays.isEmpty()) return groups
        val result = groups.filter { it !in strays }.toMutableList()
        for (stray in strays) {
            val place = stray.tracks.first().let { it.folderId to it.dirRef }
            val homes =
                result.withIndex().filter { (_, group) ->
                    group.playableCount > 0 && group.tracks.any { (it.folderId to it.dirRef) == place }
                }
            val home = homes.singleOrNull()
            if (home == null) {
                result += stray
            } else {
                result[home.index] = home.value.copy(tracks = home.value.tracks + stray.tracks)
            }
        }
        return result
    }

    /** The details of an album made of [tracks] under [key]: also used when an album's tracks change. */
    fun album(
        key: String,
        tracks: List<GroupInput>,
    ): GroupedAlbum {
        val ordered = tracks.sortedWith(PLAY_ORDER)
        val (artist, kind) = artistOf(key, ordered)
        return GroupedAlbum(
            key = key,
            title = ordered.firstNotNullOfOrNull { it.tags.album },
            artist = artist,
            artistKind = kind,
            releaseDate = releaseDateOf(ordered),
            genre = genreOf(ordered),
            tracks = ordered,
        )
    }

    private fun artistOf(
        key: String,
        tracks: List<GroupInput>,
    ): Pair<String?, ArtistKind> {
        if (key.startsWith(prefix(VARIOUS))) return null to ArtistKind.Various
        if (key.startsWith(prefix(TAGGED))) {
            val shown =
                tracks.firstNotNullOfOrNull { it.tags.albumArtist } ?: tracks.firstNotNullOfOrNull { it.tags.artist }
            return shown to ArtistKind.Tag
        }
        val artists = tracks.mapNotNull { it.tags.artist }
        return when (artists.map(::norm).toSet().size) {
            0 -> null to ArtistKind.Unknown
            1 -> artists.first() to ArtistKind.Tag
            else -> null to ArtistKind.Various
        }
    }

    /** The earliest year; within it, the most precise date given (FR-011). */
    private fun releaseDateOf(tracks: List<GroupInput>): ReleaseDate? {
        val dates = tracks.mapNotNull { it.tags.releaseDate }
        val year = dates.minOfOrNull { it.year } ?: return null
        return dates
            .filter { it.year == year }
            .sortedWith(compareByDescending<ReleaseDate> { it.precision }.thenBy { it.iso })
            .first()
    }

    /** The most common genre; a tie goes to the one on the earliest track. */
    private fun genreOf(tracks: List<GroupInput>): String? {
        val genres = tracks.mapNotNull { it.tags.genre }
        if (genres.isEmpty()) return null
        val counts = genres.groupingBy(::norm).eachCount()
        val best = counts.values.max()
        return genres.first { counts.getValue(norm(it)) == best }
    }

    /** Case and spacing don't make a different album. */
    private fun norm(text: String): String =
        text
            .lowercase()
            .split(WHITESPACE)
            .filter { it.isNotEmpty() }
            .joinToString(" ")

    private val WHITESPACE = Regex("""\s+""")

    /** Each part with its length, so no name can run into the next part. */
    private fun key(vararg parts: String): String = parts.joinToString("") { prefix(it) }

    private fun prefix(part: String): String = "${part.length}:$part"

    private fun <K> LinkedHashMap<K, MutableList<GroupInput>>.add(
        key: K,
        file: GroupInput,
    ) {
        getOrPut(key) { mutableListOf() } += file
    }

    private const val TAGGED = "a"
    private const val VARIOUS = "v"
    private const val NO_ARTIST = "n"
    private const val UNTAGGED = "u"

    /** Disc (missing counts as 1), number (missing ones last), then path and reference: stable. */
    val PLAY_ORDER: Comparator<GroupInput> =
        compareBy<GroupInput>({ it.tags.discNumber ?: 1 }, { it.tags.trackNumber == null }, { it.tags.trackNumber })
            .thenBy { it.sortPath }
            .thenBy { it.fileRef }
}
