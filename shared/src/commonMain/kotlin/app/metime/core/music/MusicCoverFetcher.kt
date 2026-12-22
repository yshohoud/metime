package app.metime.core.music

import app.metime.core.lookup.FetchResponse

/**
 * One request for an album's cover online (constitution III, "Album covers for local music";
 * research R14). The app performs it exactly as asked: https to public addresses only, no cookies,
 * no cache, no referrer, its identifying user agent ([MUSIC_COVER_CONTACT]); the core decides
 * everything else.
 */
data class MusicCoverRequest(
    val url: String,
    val accept: String,
    val maxBytes: Long,
    /** A picture (any image type) rather than JSON. */
    val picture: Boolean,
) {
    /** The address holds the album's and artist's names: never in logs (Constitution X). */
    override fun toString(): String = "MusicCoverRequest(picture=$picture)"
}

/** Performs [MusicCoverRequest]s for the core. */
fun interface MusicCoverFetcher {
    suspend fun fetch(request: MusicCoverRequest): FetchResponse
}

/**
 * The public contact the user agent names, as Wikimedia's and MusicBrainz's rules require (never
 * anything about the user). Placeholder until the owner names MeTime's support address.
 */
const val MUSIC_COVER_CONTACT = "https://metime.app/support"
