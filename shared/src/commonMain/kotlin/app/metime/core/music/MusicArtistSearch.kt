package app.metime.core.music

import app.metime.core.lookup.Html
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Who made a picture found online and under what licence, shown with it (research R15). */
data class PictureCredit(
    val author: String?,
    /** The licence's short name: "CC BY 3.0", "Public domain". */
    val license: String,
    /** The picture's page on Wikimedia Commons, with its full licence. */
    val page: String,
) {
    override fun toString(): String = "PictureCredit"
}

/**
 * Finding an artist's photo for an album without any cover (constitution III, "Album covers for local
 * music"; research R15). Wikidata's search finds the artist by the tagged name, among items with a
 * MusicBrainz artist ID (property P434) only, so a museum or statue of the same name is never
 * found; when no name or several match, the album's songs tell who performed them
 * ([MusicArtistFinder]). The item's picture (P18) is a freely licensed file on Wikimedia Commons,
 * whose details name the author and licence to credit. Pure functions, like [MusicCoverSearch].
 */
@Suppress("TooManyFunctions") // The lookup's addresses and its answers, in one owner (R15).
object MusicArtistSearch {
    const val MUSIC_ARTIST_COMMONS_API = "https://commons.wikimedia.org/w/api.php"

    /** The matching rules' version, kept with each "none": raise it to look those artists up again. */
    const val MUSIC_ARTIST_MATCHER_VERSION = 1

    /** The width asked for: one of the sizes Wikimedia serves (mediawiki.org/wiki/Common_thumbnail_sizes). */
    const val MUSIC_ARTIST_PHOTO_WIDTH = 960

    /** The languages an artist's names are compared in: tags may be in the artist's own script. */
    private const val MUSIC_ARTIST_LANGUAGES = "en|mul|ar|fa|he|tr|fr|de|es|pt|it|el|ru|hi|ja|ko|zh"

    /** How closely a found name must match the tagged one (shared words, 0–1). */
    private const val MUSIC_ARTIST_NAME_MATCH = 0.75

    private const val MUSIC_ARTIST_AUTHOR_CHARS = 200

    /** Artists read from a search by name: enough to see that several have it (and all one request takes). */
    const val MUSIC_ARTIST_HITS = 50

    /** Songs and albums read from a search by title. */
    const val MUSIC_ARTIST_WORKS = 20

    /** How closely a found song's name must match the title searched for: the same but for spelling. */
    private const val MUSIC_ARTIST_TITLE_MATCH = 0.9

    /** Songs asked about, at most, when the name alone doesn't tell who the artist is. */
    const val MUSIC_ARTIST_SONGS = 3

    /** "Track 7" and the like: not a song's name. */
    private val UNTITLED = Regex("""(audio\s*)?track\s*[0-9]*|[0-9]+""", RegexOption.IGNORE_CASE)

    /** Words of acts that play other artists' songs: their songs would name the original artist. */
    private val OTHERS_SONGS =
        setOf("tribute", "karaoke", "cover", "covers", "instrumentals", "lullaby", "plays", "performs", "salute")

    private const val COMMONS_PAGE = "https://commons.wikimedia.org/"
    private val COMMONS_PICTURE = Regex("^https://(upload|thumb)\\.wikimedia\\.org/")
    private val HIDDEN = Regex("""<span[^>]*display:\s*none[^>]*>.*?</span>""", RegexOption.IGNORE_CASE)

    /** Licences the app can follow by showing the credit; any other (GFDL only, say) isn't used. */
    private val LICENSE =
        Regex(
            """^(CC0|CC BY(-SA)?\b|Public domain|PD\b|Copyrighted free use|No restrictions|Attribution\b)""",
            RegexOption.IGNORE_CASE,
        )
    private val NEEDS_AUTHOR = Regex("""^(CC BY|Attribution)""", RegexOption.IGNORE_CASE)

    fun searchUrl(artist: String): String =
        MusicCoverSearch.url(
            MusicCoverSearch.MUSIC_COVER_SEARCH_API,
            "action" to "query",
            "list" to "search",
            "srsearch" to "${MusicCoverSearch.searchTerms(MusicCoverSearch.words(artist))} haswbstatement:P434",
            "srlimit" to MUSIC_ARTIST_HITS.toString(),
            "srprop" to "",
            "format" to "json",
        )

    /** The found items' names only: all of a famous artist's claims would be too large an answer. */
    fun namesUrl(ids: List<String>): String =
        MusicCoverSearch.url(
            MusicCoverSearch.MUSIC_COVER_SEARCH_API,
            "action" to "wbgetentities",
            "ids" to ids.joinToString("|"),
            "props" to "labels|aliases",
            "languages" to MUSIC_ARTIST_LANGUAGES,
            "format" to "json",
        )

    /**
     * The found items that may be [artist]: those whose name matches best. Several when they match as
     * well (two bands called the same), which [MusicArtistFinder] settles by the album's songs.
     */
    fun matches(
        json: String,
        ids: List<String>,
        artist: String,
    ): List<String> {
        val scored =
            names(json, ids)
                .mapValues { (_, names) ->
                    names.maxOfOrNull { ArtistNames.similarity(ArtistNames.words(artist), ArtistNames.words(it)) }
                        ?: 0.0
                }.filterValues { it >= MUSIC_ARTIST_NAME_MATCH }
        val best = scored.values.maxOrNull() ?: return emptyList()
        return scored.filterValues { it == best }.keys.toList()
    }

    /**
     * The titles that can tell who performed the album: its own, then up to
     * [MUSIC_ARTIST_SONGS] of its songs, those of several words first (they name fewer songs).
     */
    fun titles(
        album: String,
        songs: List<String>,
    ): List<String> {
        val telling = songs.mapNotNull(::telling).sortedBy { if (MusicCoverSearch.words(it).size > 1) 0 else 1 }
        val own = listOfNotNull(telling(album))
        return (own + telling.filter { it.lowercase() != own.firstOrNull()?.lowercase() })
            .distinctBy { it.lowercase() }
            .take(own.size + MUSIC_ARTIST_SONGS)
    }

    /** [title] as searched; null when it names nothing ("Track 1", "÷"): the search would find anything. */
    private fun telling(title: String): String? =
        MusicCoverSearch.searchTitle(title).takeIf { MusicCoverSearch.words(it).isNotEmpty() && !UNTITLED.matches(it) }

    /** Songs and albums called [title] that name their performer (P175): one of [among], when given. */
    fun performedUrl(
        title: String,
        among: List<String> = emptyList(),
    ): String {
        val by = if (among.isEmpty()) "P175" else among.joinToString("|") { "P175=$it" }
        return MusicCoverSearch.url(
            MusicCoverSearch.MUSIC_COVER_SEARCH_API,
            "action" to "query",
            "list" to "search",
            "srsearch" to "${MusicCoverSearch.searchTerms(MusicCoverSearch.words(title))} haswbstatement:$by",
            "srlimit" to MUSIC_ARTIST_WORKS.toString(),
            "srprop" to "",
            "format" to "json",
        )
    }

    /** Which of the found songs and albums are called [title]: the search also finds longer names. */
    fun called(
        title: String,
        json: String,
        ids: List<String>,
    ): List<String> {
        val words = titleWords(title)
        return names(json, ids)
            .filterValues { names ->
                names.any {
                    ArtistNames.similarity(words, titleWords(it)) >=
                        MUSIC_ARTIST_TITLE_MATCH
                }
            }.keys
            .toList()
    }

    private fun titleWords(title: String): Set<String> =
        MusicCoverSearch.words(MusicCoverSearch.searchTitle(title)).map { it.lowercase() }.toSet()

    fun performersUrl(ids: List<String>): String =
        MusicCoverSearch.url(
            MusicCoverSearch.MUSIC_COVER_SEARCH_API,
            "action" to "wbgetentities",
            "ids" to ids.joinToString("|"),
            "props" to "claims",
            "format" to "json",
        )

    /** Everyone the found songs and albums name as a performer, each once. */
    fun performers(json: String): Set<String> {
        val entities = (MusicCoverSearch.parse(json)?.get("entities") as? JsonObject)?.values.orEmpty()
        return entities
            .flatMap { (((it as? JsonObject)?.get("claims") as? JsonObject)?.get("P175") as? JsonArray).orEmpty() }
            .mapNotNull { text((value(it) as? JsonObject)?.get("id")) }
            .toSet()
    }

    /** Whether songs may tell who [artist] is: a tribute or karaoke act plays someone else's. */
    fun playsOwnSongs(artist: String): Boolean = ArtistNames.words(artist).none { it in OTHERS_SONGS }

    /** Which performers of the album's songs may be [artist] under another spelling ([ArtistNames.mayBe]). */
    fun alike(
        json: String,
        ids: List<String>,
        artist: String,
    ): Set<String> {
        val tagged = ArtistNames.words(artist)
        return names(json, ids)
            .filterValues { names -> names.any { ArtistNames.mayBe(tagged, ArtistNames.words(it)) } }
            .keys
    }

    fun photoClaimUrl(id: String): String =
        MusicCoverSearch.url(
            MusicCoverSearch.MUSIC_COVER_SEARCH_API,
            "action" to "wbgetclaims",
            "entity" to id,
            "property" to "P18",
            "format" to "json",
        )

    /** The name of the artist's picture on Wikimedia Commons, or null when the item has none. */
    fun photoFile(json: String): String? {
        val claims = ((MusicCoverSearch.parse(json)?.get("claims") as? JsonObject)?.get("P18") as? JsonArray).orEmpty()
        return claims
            .mapNotNull { it as? JsonObject }
            .filter { (it["rank"] as? JsonPrimitive)?.content != "deprecated" }
            .sortedBy { if ((it["rank"] as? JsonPrimitive)?.content == "preferred") 0 else 1 }
            .firstNotNullOfOrNull { text(value(it)) }
    }

    /** The picture's address at a size Wikimedia serves, its author and its licence. */
    fun photoDetailsUrl(file: String): String =
        MusicCoverSearch.url(
            MUSIC_ARTIST_COMMONS_API,
            "action" to "query",
            "prop" to "imageinfo",
            "titles" to "File:$file",
            "iiprop" to "url|extmetadata",
            "iiurlwidth" to MUSIC_ARTIST_PHOTO_WIDTH.toString(),
            "iiextmetadatafilter" to "Attribution|Artist|LicenseShortName",
            "iiextmetadatalanguage" to "en",
            "format" to "json",
        )

    /** Where the photo is and how to credit it; null when its licence can't be followed. */
    fun photo(json: String): Pair<String, PictureCredit>? {
        val pages = (MusicCoverSearch.parse(json)?.get("query") as? JsonObject)?.get("pages") as? JsonObject
        val info =
            (
                (pages?.values?.firstOrNull() as? JsonObject)?.get(
                    "imageinfo",
                ) as? JsonArray
            )?.firstOrNull() as? JsonObject
        val address = text(info?.get("thumburl"))?.takeIf { COMMONS_PICTURE.containsMatchIn(it) }
        val page = text(info?.get("descriptionurl"))?.takeIf { it.startsWith(COMMONS_PAGE) }
        val details = info?.get("extmetadata") as? JsonObject
        val license = plain(details, "LicenseShortName")?.takeIf { LICENSE.containsMatchIn(it) }
        if (address == null || page == null || license == null) return null
        // The author's own wording, when they gave one, replaces their name (CommonsMetadata's rule).
        val author = plain(details, "Attribution") ?: plain(details, "Artist")
        if (author == null && NEEDS_AUTHOR.containsMatchIn(license)) return null
        return address to PictureCredit(author, license, page)
    }

    /** A detail's value, which Commons writes as HTML, as plain text. */
    private fun plain(
        details: JsonObject?,
        field: String,
    ): String? =
        text((details?.get(field) as? JsonObject)?.get("value"))
            ?.let { Html.text(it.replace(HIDDEN, "")) }
            ?.split(Regex("\\s+"))
            ?.joinToString(" ")
            ?.trim()
            ?.take(MUSIC_ARTIST_AUTHOR_CHARS)
            ?.takeIf { it.isNotEmpty() }

    private fun text(value: JsonElement?): String? = (value as? JsonPrimitive)?.takeIf { it.isString }?.content

    /** A statement's value. */
    private fun value(claim: JsonElement): JsonElement? =
        (((claim as? JsonObject)?.get("mainsnak") as? JsonObject)?.get("datavalue") as? JsonObject)?.get("value")

    /** Each found item's labels and aliases in every language asked for. */
    private fun names(
        json: String,
        ids: List<String>,
    ): Map<String, List<String>> {
        val entities = MusicCoverSearch.parse(json)?.get("entities") as? JsonObject ?: return emptyMap()
        return ids.associateWith { id ->
            val entity = entities[id] as? JsonObject
            val labels = (entity?.get("labels") as? JsonObject)?.values.orEmpty()
            val aliases =
                (
                    entity?.get(
                        "aliases",
                    ) as? JsonObject
                )?.values.orEmpty().flatMap { (it as? JsonArray).orEmpty() }
            (labels + aliases).mapNotNull { text((it as? JsonObject)?.get("value")) }
        }
    }
}

private fun JsonArray?.orEmpty(): List<JsonElement> = this ?: emptyList()

private fun Collection<JsonElement>?.orEmpty(): Collection<JsonElement> = this ?: emptyList()
