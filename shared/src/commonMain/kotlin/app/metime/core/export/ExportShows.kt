package app.metime.core.export

import app.metime.core.capture.LinkNormalizer
import app.metime.core.shows.FeedContentSanitizer
import app.metime.db.LibraryDatabase

/** Shows and episodes in the export (research R14). */
internal object ExportShows {
    /** Query parameter names that carry access, matched as whole parts of a name (`auth_token`, `private_key`). */
    private val keyWords =
        listOf("key", "token", "auth", "secret", "password", "passwd", "sig", "signature", "session", "access")

    /** A path segment this long, of letters and digits, reads as a key rather than a name. */
    private const val KEY_SEGMENT_MIN = 20

    /**
     * Whether a feed's or file's address may give access to a private feed (research R14): a user
     * in it, a query parameter named like a key, or a long random-looking path segment (a token, a
     * UUID, long hex), with or without a file extension.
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
        if (names.any(::namesAKey)) return true
        return url
            .substringAfter("://")
            .substringBefore('?')
            .substringBefore('#')
            .split('/')
            .drop(1)
            .any { looksRandom(it.substringBeforeLast('.')) }
    }

    /** `key`, `auth_token`, `private-key`, `apikey`, `accessToken`; not `monkey` or `page`. */
    private fun namesAKey(name: String): Boolean =
        name.split('_', '-', '.').any { it in keyWords } || joinedKeyEnds.any { name.endsWith(it) && name != it }

    private val joinedKeyEnds = listOf("apikey", "accesskey", "token", "secret", "password")

    /**
     * A token rather than words: a UUID, or a piece between hyphens or underscores that's long,
     * letters and digits only, with digits mixed in ("the-daily-show-2024" is words, never a key).
     */
    private fun looksRandom(segment: String): Boolean =
        uuid.matches(segment) || segment.split('-', '_').any(::looksLikeToken)

    private val uuid = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")

    private fun looksLikeToken(piece: String): Boolean {
        if (piece.length < KEY_SEGMENT_MIN || !piece.all { it.isLetterOrDigit() }) return false
        val longestLetters = Regex("[A-Za-z]+").findAll(piece).maxOfOrNull { it.value.length } ?: 0
        return piece.count { it.isDigit() } >= DIGITS_MIN && longestLetters <= LETTER_RUN_MAX
    }

    private const val DIGITS_MIN = 4
    private const val LETTER_RUN_MAX = 16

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
                // Episode files often carry the same token as the feed.
                feedAddressMayBePrivate =
                    feedAddressMayBePrivate(show.feed_url) ||
                        db.feedEpisodeQueries
                            .exportForShow(itemId)
                            .executeAsList()
                            .any { episode -> episode.media_url?.let(::feedAddressMayBePrivate) == true },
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
