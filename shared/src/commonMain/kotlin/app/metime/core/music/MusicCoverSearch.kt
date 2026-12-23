package app.metime.core.music

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Finding an album's cover online (constitution III, "Album covers for local music"; research R14).
 * Wikidata's search (its data is CC0) finds the album by its tagged name and artist; the album's
 * MusicBrainz release group (Wikidata property P436) names its cover in the Cover Art Archive. Only
 * the album's and artist's names are ever sent: never file names, paths or anything about the user.
 * Pure functions: the core decides, the apps only fetch.
 */
@Suppress("TooManyFunctions") // The search's addresses, its answers and the matching rules, in one owner (R14).
object MusicCoverSearch {
    const val MUSIC_COVER_SEARCH_API = "https://www.wikidata.org/w/api.php"
    const val MUSIC_COVER_ARCHIVE = "https://coverartarchive.org/release-group/"

    /**
     * The matching rules' version, kept with each "not found": raise it whenever the search or the
     * matching changes, so albums an older version didn't find are looked up again (research R14).
     */
    const val MUSIC_COVER_MATCHER_VERSION = 1

    /** Search hits whose details are asked for. */
    const val MUSIC_COVER_HITS = 5

    /** The longest search text sent (Wikidata refuses very long ones with request_too_long). */
    const val MUSIC_COVER_SEARCH_CHARS = 200

    /** The cover sizes asked for, best first: the Cover Art Archive's 1200- and 500-pixel fronts. */
    private const val MUSIC_COVER_SIDE_LARGE = 1_200
    private const val MUSIC_COVER_SIDE_SMALL = 500
    private val MUSIC_COVER_SIDES = listOf(MUSIC_COVER_SIDE_LARGE, MUSIC_COVER_SIDE_SMALL)

    /** A year's century, written out in front of a short year ("81" of "1980–81"). */
    private const val CENTURY_DIGITS = 2

    /** How closely a found album's name must match the tagged one (shared words, 0–1). */
    private const val MUSIC_COVER_NAME_MATCH = 0.5

    private val RELEASE_GROUP = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
    private val ITEM = Regex("^Q[0-9]+$")

    /** A trailing "(Disc 1)", "[Explicit]", "(Deluxe Edition)" and the like. */
    private val EDITION_MARK =
        Regex(
            """\s*[(\[][^()\[\]]*\b(disc\s*[0-9]*|disk\s*[0-9]*|cd\s*[0-9]*|deluxe|edition|remaster(ed)?|""" +
                """explicit|parental advisory|single|bonus|expanded|anniversary|clean|mono|stereo|ep)\b""" +
                """[^()\[\]]*[)\]]\s*$""",
            RegexOption.IGNORE_CASE,
        )

    /** A trailing "Disc 1", "- CD 2". */
    private val DISC_MARK = Regex("""\s*[-–:]?\s*\b(disc|disk|cd)\s*[0-9]+\s*$""", RegexOption.IGNORE_CASE)

    /** Words that join a band to its leader's name ("Bob Seger & the Silver Bullet Band"). */
    private val ARTIST_JOINS = Regex("""\s+(&|and|with|feat\.?|featuring|x)\s+""", RegexOption.IGNORE_CASE)

    /** A year range written short ("1980–81"), read as both years. */
    private val YEAR_RANGE = Regex("""\b((?:1[89]|20)([0-9]{2}))\s*[-–—/]\s*([0-9]{2})\b""")

    /** Album artists that name no one: such albums are never looked up. */
    private val NO_ONE = setOf("various artists", "various", "va", "unknown artist")

    /** Wikidata API errors that mean "busy, ask later"; any other error is about the request itself. */
    private val BUSY_ERRORS = setOf("ratelimited", "maxlag")

    /** The album name as searched: disc and edition marks left out. */
    fun searchTitle(album: String): String {
        var title = album.trim()
        while (true) {
            val shorter = title.replace(EDITION_MARK, "").replace(DISC_MARK, "").trim()
            if (shorter == title || shorter.isEmpty()) return title
            title = shorter
        }
    }

    /**
     * Wikidata's search for albums that have a MusicBrainz release group, by name and artist.
     *
     * No `maxlag` parameter, on purpose: tried live on 2026-12-22, Wikidata refused every read with
     * "maxlag: Waiting for wdqs1020: 27.15 seconds lagged", because maxlag also waits for the query
     * service's replicas, which only matters to bots that edit. These are reads, one at a time, with
     * a pause between them; a busy answer (429, 5xx, "ratelimited") and its Retry-After still stop
     * the run (research R14).
     */
    fun searchUrl(
        album: String,
        artist: String,
    ): String {
        val terms = searchTerms(words(searchTitle(album)) + words(artist))
        return url(
            MUSIC_COVER_SEARCH_API,
            "action" to "query",
            "list" to "search",
            "srsearch" to "$terms haswbstatement:P436",
            "srlimit" to MUSIC_COVER_HITS.toString(),
            "srprop" to "",
            "format" to "json",
        )
    }

    /** As many of [words] as fit in the longest search text sent. */
    internal fun searchTerms(words: List<String>): String {
        val terms = StringBuilder()
        for (word in words) {
            val room = MUSIC_COVER_SEARCH_CHARS - terms.length - (if (terms.isEmpty()) 0 else 1)
            if (word.length > room) {
                if (terms.isEmpty()) terms.append(word.take(MUSIC_COVER_SEARCH_CHARS))
                break
            }
            if (terms.isNotEmpty()) terms.append(' ')
            terms.append(word)
        }
        return terms.toString()
    }

    /** What a Wikidata answer is (research R14). */
    enum class Answer {
        /** Usable. */
        OK,

        /** Busy ("ratelimited", "maxlag"), or not JSON at all (a sign-in page on hotel Wi-Fi): ask later. */
        BUSY,

        /** An error about the request itself ("request_too_long"): asking again won't change it. */
        REFUSED,
    }

    fun answer(json: String): Answer {
        val parsed = parse(json) ?: return Answer.BUSY
        val error = parsed["error"] ?: return Answer.OK
        val code = ((error as? JsonObject)?.get("code") as? JsonPrimitive)?.content
        return if (code in BUSY_ERRORS) Answer.BUSY else Answer.REFUSED
    }

    /** Whether albums by [artist] are looked up: not when the tag names no one ("Various Artists"). */
    fun isSearchable(artist: String): Boolean {
        val name = words(artist).joinToString(" ").lowercase()
        return name.isNotEmpty() && name !in NO_ONE
    }

    /** The items the search found, best first. */
    fun searchHits(
        json: String,
        limit: Int = MUSIC_COVER_HITS,
    ): List<String> {
        val search = (parse(json)?.get("query") as? JsonObject)?.get("search") as? JsonArray ?: return emptyList()
        return search
            .mapNotNull { ((it as? JsonObject)?.get("title") as? JsonPrimitive)?.content }
            .filter { ITEM.matches(it) }
            .take(limit)
    }

    /** The found items' names, descriptions and release groups, in one request. */
    fun entitiesUrl(ids: List<String>): String =
        url(
            MUSIC_COVER_SEARCH_API,
            "action" to "wbgetentities",
            "ids" to ids.filter { ITEM.matches(it) }.joinToString("|"),
            "props" to "claims|labels|descriptions",
            "languages" to "en|mul",
            "format" to "json",
        )

    /** A found item that may be the album: how closely its name matches, and whether by the full artist. */
    private class Candidate(
        val score: Double,
        val byFullArtist: Boolean,
        val groups: List<String>,
    )

    /**
     * The release groups of the found item that is this album: by [artist] (who the description
     * says it is by: the full artist, else a band's leader of two words or more) and with nearly the
     * same name, numbers and all ("Now 45" is never "Now 47"). An item by the full artist wins over
     * one by the leader. Empty when none is.
     */
    fun releaseGroups(
        json: String,
        ids: List<String>,
        album: String,
        artist: String,
    ): List<String> {
        if (!isSearchable(artist)) return emptyList()
        val entities = parse(json)?.get("entities") as? JsonObject ?: return emptyList()
        val title = nameWords(searchTitle(album))
        val numbers = title.filter { word -> word.all { it.isDigit() } }
        val full = words(artist).joinToString(" ").lowercase()
        val leader = leaderName(artist)?.takeIf { it != full }
        val candidates =
            ids.mapNotNull { entities[it] as? JsonObject }.mapNotNull { entity ->
                val groups = groups(entity)
                val label = nameWords(text(entity, "labels"))
                val score = similarity(label, title)
                val by = byWhom(text(entity, "descriptions"))
                val byFull = " $full " in by
                val byArtist = byFull || (leader != null && " $leader " in by)
                Candidate(score, byFull, groups).takeIf {
                    byArtist && score >= MUSIC_COVER_NAME_MATCH && groups.isNotEmpty() && label.containsAll(numbers)
                }
            }
        return candidates
            .filter { it.byFullArtist }
            .ifEmpty { candidates }
            .maxByOrNull { it.score }
            ?.groups
            .orEmpty()
    }

    /** The release group's front cover: 1200 pixels, else 500. */
    fun coverUrls(releaseGroup: String): List<String> = covers(releaseGroup).map { it.first }

    /** The release group's front covers with the long side each is ([MUSIC_COVER_SIDES]). */
    fun covers(releaseGroup: String): List<Pair<String, Int>> =
        if (RELEASE_GROUP.matches(releaseGroup)) {
            MUSIC_COVER_SIDES.map { "$MUSIC_COVER_ARCHIVE$releaseGroup/front-$it" to it }
        } else {
            emptyList()
        }

    /** A name's words, lower case, with short year ranges written out ("1980–81": 1980 and 1981). */
    private fun nameWords(name: String): Set<String> {
        val years =
            name.replace(YEAR_RANGE) { range ->
                val (year, _, short) = range.destructured
                "$year ${year.take(CENTURY_DIGITS)}$short"
            }
        return words(years).map { it.lowercase() }.toSet()
    }

    /** Who a description says the item is by: what follows "by", else the whole description; padded with spaces. */
    private fun byWhom(description: String): String {
        val about = " " + words(description).joinToString(" ").lowercase() + " "
        val by = about.indexOf(" by ")
        return if (by < 0) about else about.substring(by + " by".length)
    }

    private fun groups(entity: JsonObject): List<String> {
        val claims = ((entity["claims"] as? JsonObject)?.get("P436") as? JsonArray).orEmpty()
        return claims
            .mapNotNull { it as? JsonObject }
            .filter { (it["rank"] as? JsonPrimitive)?.content != "deprecated" }
            .sortedBy { if ((it["rank"] as? JsonPrimitive)?.content == "preferred") 0 else 1 }
            .mapNotNull { claim ->
                val value = ((claim["mainsnak"] as? JsonObject)?.get("datavalue") as? JsonObject)?.get("value")
                (value as? JsonPrimitive)?.takeIf { it.isString }?.content
            }.filter { RELEASE_GROUP.matches(it) }
            .distinct()
    }

    private fun text(
        entity: JsonObject,
        field: String,
    ): String {
        val byLanguage = entity[field] as? JsonObject ?: return ""
        val entry = (byLanguage["en"] ?: byLanguage["mul"]) as? JsonObject ?: return ""
        return (entry["value"] as? JsonPrimitive)?.content.orEmpty()
    }

    /**
     * The name before "&", "and", "feat." (the band's leader), when it has two words or more: one
     * word alone ("Simon" of Simon & Garfunkel) would match too many others.
     */
    private fun leaderName(artist: String): String? =
        words(artist.split(ARTIST_JOINS).first())
            .takeIf { it.size >= 2 }
            ?.joinToString(" ")
            ?.lowercase()

    private fun similarity(
        a: Set<String>,
        b: Set<String>,
    ): Double {
        val union = (a + b).size
        return if (union == 0) 0.0 else (a intersect b).size.toDouble() / union
    }

    /** Letters and digits only: search syntax (quotes, "-", "*", ":") can't reach the search. */
    internal fun words(text: String): List<String> {
        val out = mutableListOf<String>()
        val word = StringBuilder()
        for (c in text) {
            if (c.isLetterOrDigit()) {
                word.append(c)
            } else if (word.isNotEmpty()) {
                out += word.toString()
                word.clear()
            }
        }
        if (word.isNotEmpty()) out += word.toString()
        return out
    }

    internal fun parse(json: String): JsonObject? =
        try {
            Json.parseToJsonElement(json) as? JsonObject
        } catch (_: SerializationException) {
            null
        }

    internal fun url(
        base: String,
        vararg params: Pair<String, String>,
    ): String = base + "?" + params.joinToString("&") { (k, v) -> "$k=${FormEncoding.encode(v)}" }
}

/** application/x-www-form-urlencoded, UTF-8, for the cover search's query strings. */
private object FormEncoding {
    fun encode(value: String): String =
        buildString {
            for (byte in value.encodeToByteArray()) {
                val c = byte.toInt() and BYTE
                when {
                    c == ' '.code -> append('+')
                    c.toChar().let { it.isAsciiLetterOrDigit() || it in "-_.~" } && c < ASCII -> append(c.toChar())
                    else -> append('%').append(HEX_DIGITS[c shr NIBBLE]).append(HEX_DIGITS[c and LOW_NIBBLE])
                }
            }
        }

    private fun Char.isAsciiLetterOrDigit() = this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9'

    private const val HEX_DIGITS = "0123456789ABCDEF"
    private const val BYTE = 0xFF
    private const val ASCII = 0x80
    private const val NIBBLE = 4
    private const val LOW_NIBBLE = 0x0F
}

private fun JsonArray?.orEmpty(): List<JsonElement> = this ?: emptyList()
