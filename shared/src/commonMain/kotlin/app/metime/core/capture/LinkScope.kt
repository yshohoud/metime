package app.metime.core.capture

import app.metime.core.library.model.ItemKind

/** Whether a pasted link is one item, or a page that can stand for a whole show (feature 005 FR-012). */
internal object LinkScope {
    /**
     * Whether [normalized] is one post, video or episode of a known app, never a show to follow:
     * every link of the social apps, except a YouTube channel (which has a feed).
     */
    fun isSingleItem(normalized: String): Boolean {
        val recognition = SourceRecognizer.recognize(normalized)
        return when (recognition.source) {
            "youtube" -> recognition.kind != ItemKind.Link || !isYouTubeChannel(normalized)
            "tiktok", "instagram", "facebook", "x", "threads", "spotify" -> true
            "podcast" -> recognition.identityKey.startsWith("applepodcasts:") || isPodcastEpisode(normalized)
            else -> false
        }
    }

    /**
     * Whether a page at [normalized] can stand for a whole show: a site's home page or a top-level
     * one (`/blog`), a podcast directory's page or a YouTube channel. A deeper page is something on
     * the site (an article, a question, a product), whatever feeds it announces.
     */
    fun mayBeShowPage(normalized: String): Boolean =
        when {
            isSingleItem(normalized) -> false
            SourceRecognizer.recognize(normalized).source == "web" -> segments(normalized).size <= 1
            else -> true
        }

    /** An episode in another podcast app: `overcast.fm/+…`, `pca.st/episode/…`, `castbox.fm/episode/…`. */
    private fun isPodcastEpisode(normalized: String): Boolean =
        segments(normalized).let { it.firstOrNull()?.startsWith("+") == true || "episode" in it }

    private fun isYouTubeChannel(normalized: String): Boolean =
        segments(normalized).firstOrNull()?.let { it.startsWith("@") || it in setOf("channel", "c", "user") } == true

    private fun segments(normalized: String): List<String> =
        LinkNormalizer
            .parse(normalized)
            ?.path
            ?.split('/')
            ?.filter { it.isNotEmpty() }
            .orEmpty()
}
