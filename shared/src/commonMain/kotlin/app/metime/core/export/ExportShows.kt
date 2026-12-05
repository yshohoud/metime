package app.metime.core.export

import app.metime.core.capture.LinkNormalizer
import app.metime.core.shows.FeedContentSanitizer
import app.metime.db.LibraryDatabase

/** Shows and episodes in the export (research R14). */
internal object ExportShows {
    private val keyNames =
        setOf("key", "token", "auth", "secret", "password", "sig", "apikey", "api_key", "access_token")

    /** A path segment this long, with letters and digits mixed, reads as a key rather than a name. */
    private const val KEY_SEGMENT_MIN = 24

    /**
     * Whether a feed's address may give access to a private feed (research R14): a user in it, a
     * query parameter named like a key, or a long random-looking path segment.
     */
    fun feedAddressMayBePrivate(url: String): Boolean {
        val parts = LinkNormalizer.parse(url) ?: return false
        if (parts.userInfo != null) return true
        val names =
            url
                .substringAfter('?', "")
                .substringBefore('#')
                .split('&')
                .map { it.substringBefore('=').lowercase() }
        if (names.any { it in keyNames }) return true
        return url
            .substringAfter("://")
            .substringBefore('?')
            .split('/')
            .any(::looksRandom)
    }

    private fun looksRandom(segment: String): Boolean =
        segment.length >= KEY_SEGMENT_MIN &&
            segment.all { it.isLetterOrDigit() || it == '_' || it == '-' } &&
            segment.any { it.isDigit() } &&
            segment.any { it.isUpperCase() } &&
            segment.any { it.isLowerCase() }

    fun show(
        db: LibraryDatabase,
        itemId: String,
    ): ShowDto? =
        db.feedShowQueries.selectById(itemId).executeAsOneOrNull()?.let { show ->
            ShowDto(
                feedUrl = show.feed_url,
                type = show.show_type,
                author = show.author,
                // Plain text: the export carries no publisher HTML.
                description = show.description?.let(FeedContentSanitizer::plainText)?.ifEmpty { null },
                webUrl = show.web_url,
                lastCheckedAt = show.last_checked_at?.let(::isoTime),
                feedAddressMayBePrivate = feedAddressMayBePrivate(show.feed_url),
            )
        }

    fun episodes(
        db: LibraryDatabase,
        itemId: String,
    ): List<EpisodeDto> =
        db.feedEpisodeQueries.exportForShow(itemId).executeAsList().map {
            EpisodeDto(
                id = it.id,
                key = it.episode_key,
                title = it.title,
                publishedAt = it.published_at?.let(::isoTime),
                durationSeconds = it.duration_seconds,
                mediaUrl = it.media_url,
                webUrl = it.web_url,
                state = it.state,
                progressSeconds = it.progress_seconds,
                finished = it.state == "finished",
                inFeed = it.in_feed != 0L,
            )
        }
}
