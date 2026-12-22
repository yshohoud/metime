package app.metime.core.music

import app.metime.core.lookup.FetchFailure
import app.metime.core.lookup.FetchResponse
import kotlinx.coroutines.delay

/**
 * Looks up albums' covers online, one album at a time and one request at a time (research R14):
 * Wikidata's search, the found items' details, then the Cover Art Archive. Only answers about the
 * album itself mean its cover isn't found ([Outcome.NotFound]): a search that works and finds no
 * usable hit, no matching item, no picture in any size, or an API error about the request. Anything
 * that is the service's trouble (busy, out of reach, or refusing the request: a 4xx other than 404,
 * a blocked redirect, a body too large or not JSON) ends the run ([Outcome.Stop]) with nothing
 * recorded, so no album is marked "not found" because of it.
 */
internal class MusicCovers(
    private val fetcher: MusicCoverFetcher,
    /** "Find album covers online", read again before every request (it can go off at any time). */
    private val allowed: () -> Boolean,
) {
    /** What one album's lookup came to. */
    sealed interface Outcome {
        class Found(
            val picture: ByteArray,
            /** The long side the Cover Art Archive sized it to (1200 or 500). */
            val side: Int,
        ) : Outcome

        data object NotFound : Outcome

        /**
         * The Internet Archive failed to serve this album's picture (a 5xx after the redirect): the
         * album is tried again on a later run, a few times, and the run goes on to the next album.
         */
        data object TryAgain : Outcome

        /** The service was busy, out of reach or refused the request: stop, and try again another time. */
        data class Stop(
            /** How long the service asked to be left alone (Retry-After), when it said. */
            val retryAfterSeconds: Long? = null,
        ) : Outcome

        /** The setting was turned off: stop at once, nothing recorded. */
        data object Off : Outcome
    }

    /** A JSON answer's text, or what the album's lookup comes to without it. */
    private sealed interface JsonAnswer {
        class Text(
            val text: String,
        ) : JsonAnswer

        class End(
            val outcome: Outcome,
        ) : JsonAnswer
    }

    suspend fun lookUp(job: MusicCoverJob): Outcome {
        if (!MusicCoverSearch.isSearchable(job.artist)) return Outcome.NotFound
        val search = json(MusicCoverSearch.searchUrl(job.title, job.artist))
        if (search is JsonAnswer.End) return search.outcome
        val hits = MusicCoverSearch.searchHits((search as JsonAnswer.Text).text)
        if (hits.isEmpty()) return Outcome.NotFound
        val entities = json(MusicCoverSearch.entitiesUrl(hits))
        if (entities is JsonAnswer.End) return entities.outcome
        val groups = MusicCoverSearch.releaseGroups((entities as JsonAnswer.Text).text, hits, job.title, job.artist)
        return if (groups.isEmpty()) Outcome.NotFound else cover(groups)
    }

    /** The first front cover the Cover Art Archive has for one of [groups]. */
    private suspend fun cover(groups: List<String>): Outcome {
        var archiveFailed = false
        for ((url, side) in groups.take(MUSIC_COVER_GROUPS).flatMap(MusicCoverSearch::covers)) {
            val response = get(url, picture = true) ?: return Outcome.Off
            when (val picture = picture(response, side)) {
                PictureAnswer.Next -> Unit
                PictureAnswer.ArchiveFailed -> archiveFailed = true
                is PictureAnswer.End -> return picture.outcome
            }
        }
        return if (archiveFailed) Outcome.TryAgain else Outcome.NotFound
    }

    private sealed interface PictureAnswer {
        /** Not there in this size (404), or not one this album can use: the next size or release group. */
        data object Next : PictureAnswer

        /** The Internet Archive's own failure for this item: the next size, and this album again later. */
        data object ArchiveFailed : PictureAnswer

        class End(
            val outcome: Outcome,
        ) : PictureAnswer
    }

    /**
     * What a picture answer means. The Cover Art Archive answers itself (coverartarchive.org: 404
     * when it has none, 503 when it's rate limiting) or redirects to the Internet Archive, which
     * serves the item; [FetchResponse.Body.finalUrl] tells them apart.
     */
    private fun picture(
        response: FetchResponse,
        side: Int,
    ): PictureAnswer =
        when (response) {
            is FetchResponse.Body -> picture(response, side)
            is FetchResponse.Failure ->
                when (response.kind) {
                    // Too large or not a picture: this size of this album only.
                    FetchFailure.TOO_LARGE, FetchFailure.NOT_TEXT -> PictureAnswer.Next
                    FetchFailure.TIMEOUT, FetchFailure.NETWORK, FetchFailure.BLOCKED_REDIRECT ->
                        PictureAnswer.End(Outcome.Stop())
                }
            is FetchResponse.SystemPreview -> PictureAnswer.End(Outcome.Stop())
        }

    private fun picture(
        body: FetchResponse.Body,
        side: Int,
    ): PictureAnswer {
        val fromArchive = isInternetArchive(body.finalUrl)
        val status = body.status
        return when {
            status == HTTP_OK && !body.truncated -> PictureAnswer.End(Outcome.Found(body.bytes, side))
            status == HTTP_OK || status == HTTP_NOT_FOUND -> PictureAnswer.Next
            // One item the Internet Archive won't serve (taken down, dark): that album's answer.
            fromArchive && status == HTTP_FORBIDDEN -> PictureAnswer.Next
            fromArchive && status in HTTP_SERVER_ERRORS -> PictureAnswer.ArchiveFailed
            // 429 from either, the Cover Art Archive's own 503 (its rate limit) or another refusal.
            else -> PictureAnswer.End(Outcome.Stop(body.retryAfterSeconds))
        }
    }

    private suspend fun json(url: String): JsonAnswer {
        val response = get(url, picture = false) ?: return JsonAnswer.End(Outcome.Off)
        val body =
            when (response) {
                is FetchResponse.Body -> response
                // A timeout or no network, a blocked redirect, too large or not JSON: the service's trouble.
                is FetchResponse.Failure, is FetchResponse.SystemPreview -> return JsonAnswer.End(Outcome.Stop())
            }
        return when {
            body.status == HTTP_OK && !body.truncated -> answer(body.bytes.decodeToString())
            // api.php answers 404 only for what it doesn't have: the album's answer, not the service's.
            body.status == HTTP_NOT_FOUND -> JsonAnswer.End(Outcome.NotFound)
            // Busy (429, 5xx), refused (another 4xx, a proxy or a blocked user agent) or cut short.
            else -> JsonAnswer.End(Outcome.Stop(body.retryAfterSeconds))
        }
    }

    private fun answer(text: String): JsonAnswer =
        when (MusicCoverSearch.answer(text)) {
            MusicCoverSearch.Answer.OK -> JsonAnswer.Text(text)
            MusicCoverSearch.Answer.BUSY -> JsonAnswer.End(Outcome.Stop())
            MusicCoverSearch.Answer.REFUSED -> JsonAnswer.End(Outcome.NotFound)
        }

    /** The answer, or null when the setting was turned off meanwhile: then nothing is sent. */
    private suspend fun get(
        url: String,
        picture: Boolean,
    ): FetchResponse? {
        // Gently: Wikimedia asks clients to keep to a request at a time and slow down when told.
        delay(MUSIC_COVER_PAUSE_MILLIS)
        if (!allowed()) return null
        return fetcher.fetch(
            if (picture) {
                MusicCoverRequest(url, "image/*", MUSIC_COVER_PICTURE_BYTES, picture = true)
            } else {
                MusicCoverRequest(url, "application/json", MUSIC_COVER_JSON_BYTES, picture = false)
            },
        )
    }

    companion object {
        const val MUSIC_COVER_PAUSE_MILLIS = 1_500L
        const val MUSIC_COVER_JSON_BYTES = 512L * 1024
        const val MUSIC_COVER_PICTURE_BYTES = 8L * 1024 * 1024

        /** Release groups of one album tried at most (an album can have several). */
        const val MUSIC_COVER_GROUPS = 3

        /** The Cover Art Archive's own host; its pictures are served from the Internet Archive's. */
        private const val MUSIC_COVER_ARCHIVE_HOST = "coverartarchive.org"
        private const val MUSIC_COVER_INTERNET_ARCHIVE_HOST = "archive.org"
        private const val HTTP_OK = 200
        private const val HTTP_FORBIDDEN = 403
        private const val HTTP_NOT_FOUND = 404
        private val HTTP_SERVER_ERRORS = 500..599

        /** Whether [url] is on the Internet Archive (archive.org or a subdomain), not the Cover Art Archive. */
        fun isInternetArchive(url: String): Boolean {
            val host = host(url)
            return host != MUSIC_COVER_ARCHIVE_HOST &&
                (host == MUSIC_COVER_INTERNET_ARCHIVE_HOST || host.endsWith(".$MUSIC_COVER_INTERNET_ARCHIVE_HOST"))
        }

        /** The host of an absolute URL, lower case, without user info or port. */
        private fun host(url: String): String =
            url
                .substringAfter("://", missingDelimiterValue = "")
                .substringBefore('/')
                .substringBefore('?')
                .substringBefore('#')
                .substringAfterLast('@')
                .substringBefore(':')
                .lowercase()
    }
}
