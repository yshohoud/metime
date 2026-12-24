package app.metime.core.music

/**
 * Who an album's artist is on Wikidata (research R15). Usually the tagged name says it, and nothing
 * else is sent. When several artists have that name, or none does, the album's title and up to
 * [MusicArtistSearch.MUSIC_ARTIST_SONGS] of its songs are looked up to see who performed them. No
 * answer rather than a doubtful one: a wrong person's photo is worse than the placeholder.
 */
internal class MusicArtistFinder(
    /** Asks for an address; null when the lookup must end ([MusicCovers] keeps why). */
    private val ask: suspend (url: String) -> String?,
) {
    /** Who has a tagged name: [certain] when the search showed everyone who might. */
    private class Named(
        val ids: List<String>,
        val certain: Boolean,
    )

    /** Who performed the works of a title: [all] when the search showed every one of them. */
    private class Performers(
        val ids: Set<String>,
        val all: Boolean,
    )

    /** What the names found, by tagged artist: an artist's other albums don't ask again. */
    private val named = HashMap<String, Named>()

    sealed interface Result {
        data class Found(
            val id: String,
        ) : Result

        data object Unknown : Result

        /** A request ended the lookup. */
        data object Ended : Result
    }

    suspend fun find(job: ArtistPhotoJob): Result {
        val matches = named[job.artist] ?: byName(job.artist)?.also { named[job.artist] = it } ?: return Result.Ended
        val titles = MusicArtistSearch.titles(job.title, job.songs)
        return when {
            matches.ids.size == 1 && matches.certain -> Result.Found(matches.ids.single())
            matches.ids.isNotEmpty() -> amongNamesakes(matches.ids, titles)
            MusicArtistSearch.playsOwnSongs(job.artist) -> bySongs(job.artist, titles)
            else -> Result.Unknown
        }
    }

    private suspend fun byName(artist: String): Named? {
        val limit = MusicArtistSearch.MUSIC_ARTIST_HITS
        val hits = MusicCoverSearch.searchHits(ask(MusicArtistSearch.searchUrl(artist)) ?: return null, limit)
        if (hits.isEmpty()) return Named(emptyList(), certain = true)
        val names = ask(MusicArtistSearch.namesUrl(hits)) ?: return null
        return Named(MusicArtistSearch.matches(names, hits, artist), certain = hits.size < limit)
    }

    /** Several artists have (or may have) the name: the one who alone performed one of [titles]. */
    private suspend fun amongNamesakes(
        namesakes: List<String>,
        titles: List<String>,
    ): Result {
        // More than one search can name: too common a name to settle.
        if (namesakes.size > MUSIC_ARTIST_NAMESAKES) return Result.Unknown
        for (title in titles) {
            val performers = performers(title, namesakes) ?: return Result.Ended
            val one = namesakes.singleOrNull { it in performers.ids }
            // With works left unread, another namesake may have performed it too.
            if (one != null && performers.all) return Result.Found(one)
        }
        return Result.Unknown
    }

    /**
     * No artist has the name as tagged ("Ann Sample Orchestra", a misspelling): whoever performed one
     * of [titles] and whose own name may be the same. Anyone else who did is the original artist of a
     * song covered here.
     */
    private suspend fun bySongs(
        artist: String,
        titles: List<String>,
    ): Result {
        for (title in titles) {
            val performers = performers(title, emptyList()) ?: return Result.Ended
            val ids = performers.ids.take(MusicArtistSearch.MUSIC_ARTIST_HITS)
            if (ids.isEmpty()) continue
            val names = ask(MusicArtistSearch.namesUrl(ids)) ?: return Result.Ended
            MusicArtistSearch.alike(names, ids, artist).singleOrNull()?.let { return Result.Found(it) }
        }
        return Result.Unknown
    }

    private suspend fun performers(
        title: String,
        among: List<String>,
    ): Performers? {
        val limit = MusicArtistSearch.MUSIC_ARTIST_WORKS
        val hits =
            MusicCoverSearch.searchHits(ask(MusicArtistSearch.performedUrl(title, among)) ?: return null, limit)
        val works = called(title, hits) ?: return null
        val all = hits.size < limit && works.size <= MUSIC_ARTIST_WORKS_READ
        if (works.isEmpty()) return Performers(emptySet(), all)
        val claims = ask(MusicArtistSearch.performersUrl(works.take(MUSIC_ARTIST_WORKS_READ)))
        return claims?.let { Performers(MusicArtistSearch.performers(it), all) }
    }

    private suspend fun called(
        title: String,
        hits: List<String>,
    ): List<String>? =
        if (hits.isEmpty()) {
            hits
        } else {
            ask(
                MusicArtistSearch.namesUrl(hits),
            )?.let { MusicArtistSearch.called(title, it, hits) }
        }

    private companion object {
        /** Artists of one name told apart by songs, at most. */
        const val MUSIC_ARTIST_NAMESAKES = 10

        /** Works whose performers are read: their full details, about 15 KB each, must fit the answer cap. */
        const val MUSIC_ARTIST_WORKS_READ = 10
    }
}
