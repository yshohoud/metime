package app.metime.core.capture

import app.metime.core.library.model.ItemKind

/**
 * Works out a normalised link's source, kind and identity key on the device (research.md R4,
 * FR-008, FR-027). No link is rejected: anything unrecognised is a web link (Constitution II).
 */
object SourceRecognizer {
    private val youtubeHosts = setOf("youtube.com", "m.youtube.com", "music.youtube.com", "youtu.be")
    private val tiktokShortHosts = setOf("vm.tiktok.com", "vt.tiktok.com")
    private val tiktokHosts = setOf("tiktok.com", "m.tiktok.com") + tiktokShortHosts
    private val facebookHosts = setOf("facebook.com", "m.facebook.com", "fb.watch")
    private val xHosts = setOf("x.com", "twitter.com", "mobile.twitter.com", "mobile.x.com")
    private val threadsHosts = setOf("threads.net", "threads.com")
    private val podcastHosts = setOf("overcast.fm", "pca.st", "castbox.fm", "pocketcasts.com")

    private val videoId = Regex("^[A-Za-z0-9_-]{6,}$")

    /** YouTube list IDs: PL… playlists, OLAK5uy_… albums, RD… mixes, WL, LL and others. */
    private val playlistId = Regex("^[A-Za-z0-9_-]{2,64}$")
    private val digits = Regex("^[0-9]+$")
    private val appleId = Regex("^[0-9]{1,20}$")
    private val code = Regex("^[A-Za-z0-9_-]+$")

    /**
     * [supportsShows] (feature 005, research R15): where shows exist, a feed address and an Apple
     * Podcasts show link are shows; elsewhere they stay links, as in feature 003.
     */
    fun recognize(
        normalized: String,
        supportsShows: Boolean = false,
    ): Recognition {
        val parts = LinkNormalizer.parse(normalized) ?: return Recognition(WEB, ItemKind.Link, normalized)
        val host = parts.host.removePrefix("www.")
        val segments = parts.path.split('/').filter { it.isNotEmpty() }
        val params = parts.query.associate { it.substringBefore('=') to it.substringAfter('=', "") }
        val generic = LinkNormalizer.identity(normalized)
        val feed = isFeed(parts.path)
        return appleShow(host, segments, params).takeIf { supportsShows }
            ?: social(host, segments, params, generic)
            ?: audio(host, segments, params, generic)
            ?: when {
                feed && supportsShows -> Recognition(RSS, ItemKind.Show, "show:$generic")
                feed -> link(RSS, generic)
                else -> link(WEB, generic)
            }
    }

    /** The Apple Podcasts show id an identity key from [recognize] names, or null. */
    fun appleShowId(identityKey: String): String? =
        identityKey.removePrefix(APPLE_SHOW).takeIf { identityKey.startsWith(APPLE_SHOW) && digits.matches(it) }

    /** An Apple Podcasts show link; `?i=` names an episode, which isn't the show (R6). */
    private fun appleShow(
        host: String,
        segments: List<String>,
        params: Map<String, String>,
    ): Recognition? {
        if (host != "podcasts.apple.com" || "i" in params || "podcast" !in segments) return null
        val last = segments.last()
        val id = last.removePrefix("id").takeIf { last.startsWith("id") && appleId.matches(it) } ?: return null
        // A show's source is its feed's, however it was added (data-model.md).
        return Recognition(RSS, ItemKind.Show, APPLE_SHOW + id)
    }

    private fun social(
        host: String,
        segments: List<String>,
        params: Map<String, String>,
        generic: String,
    ): Recognition? =
        when (host) {
            in youtubeHosts -> youtube(host, segments, params, generic)
            in tiktokHosts -> tiktok(host, segments, generic)
            "instagram.com" -> instagram(segments, generic)
            in facebookHosts -> facebook(host, segments, params, generic)
            in xHosts -> statusId(segments)?.let { Recognition("x", ItemKind.Link, "x:$it") } ?: link("x", generic)
            in threadsHosts -> threads(segments, generic)
            else -> null
        }

    private fun audio(
        host: String,
        segments: List<String>,
        params: Map<String, String>,
        generic: String,
    ): Recognition? =
        when (host) {
            "open.spotify.com" -> spotify(segments, generic)
            "spotify.link" -> link("spotify", generic)
            "podcasts.apple.com" ->
                params["i"]?.takeIf { digits.matches(it) }?.let {
                    Recognition(PODCAST, ItemKind.PodcastEpisode, "applepodcasts:$it")
                } ?: link(PODCAST, generic)
            in podcastHosts -> Recognition(PODCAST, ItemKind.PodcastEpisode, generic)
            else -> null
        }

    private fun link(
        source: String,
        key: String,
    ) = Recognition(source, ItemKind.Link, key)

    private fun youtube(
        host: String,
        segments: List<String>,
        params: Map<String, String>,
        generic: String,
    ): Recognition {
        val id =
            when {
                host == "youtu.be" -> segments.firstOrNull()
                segments.firstOrNull() == "watch" -> params["v"]
                segments.firstOrNull() in setOf("shorts", "live", "embed") -> segments.getOrNull(1)
                else -> null
            }
        id?.takeIf { videoId.matches(it) }?.let { return Recognition("youtube", ItemKind.Video, "youtube:$it") }
        // A whole playlist; a video played from one (watch?v=…&list=…) is the video, above.
        val list = params["list"]?.takeIf { segments.firstOrNull() == "playlist" && playlistId.matches(it) }
        return list?.let { Recognition("youtube", ItemKind.Playlist, "youtube:playlist:$it") }
            ?: link("youtube", generic)
    }

    private fun tiktok(
        host: String,
        segments: List<String>,
        generic: String,
    ): Recognition {
        if (host in tiktokShortHosts) return Recognition("tiktok", ItemKind.Video, generic)
        val index = segments.indexOf("video")
        val id = segments.getOrNull(index + 1)?.takeIf { index >= 0 && digits.matches(it) }
        return id?.let { Recognition("tiktok", ItemKind.Video, "tiktok:$it") } ?: link("tiktok", generic)
    }

    private fun instagram(
        segments: List<String>,
        generic: String,
    ): Recognition {
        val code = segments.getOrNull(1)?.takeIf { code.matches(it) } ?: return link("instagram", generic)
        return when (segments.first()) {
            "reel", "reels" -> Recognition("instagram", ItemKind.Video, "instagram:$code")
            "p" -> Recognition("instagram", ItemKind.Link, "instagram:$code")
            else -> link("instagram", generic)
        }
    }

    private fun facebook(
        host: String,
        segments: List<String>,
        params: Map<String, String>,
        generic: String,
    ): Recognition {
        val video = { id: String? ->
            id?.takeIf { digits.matches(it) }?.let { Recognition("facebook", ItemKind.Video, "facebook:video:$it") }
        }
        return when {
            host == "fb.watch" -> Recognition("facebook", ItemKind.Video, generic)
            segments.firstOrNull() == "watch" -> video(params["v"]) ?: link("facebook", generic)
            segments.firstOrNull() == "reel" -> video(segments.getOrNull(1)) ?: link("facebook", generic)
            "videos" in segments ->
                video(segments.getOrNull(segments.indexOf("videos") + 1))
                    ?: link("facebook", generic)
            segments.firstOrNull() == "share" && segments.getOrNull(1) in setOf("r", "v") ->
                Recognition("facebook", ItemKind.Video, generic)
            else -> link("facebook", generic)
        }
    }

    private fun statusId(segments: List<String>): String? {
        val index = segments.indexOf("status")
        return segments.getOrNull(index + 1)?.takeIf { index >= 0 && digits.matches(it) }
    }

    private fun threads(
        segments: List<String>,
        generic: String,
    ): Recognition {
        val index = segments.indexOf("post")
        val code = segments.getOrNull(index + 1)?.takeIf { index >= 0 && code.matches(it) }
        return code?.let { Recognition("threads", ItemKind.Link, "threads:$it") } ?: link("threads", generic)
    }

    private fun spotify(
        segments: List<String>,
        generic: String,
    ): Recognition {
        val rest = if (segments.firstOrNull()?.startsWith("intl-") == true) segments.drop(1) else segments
        val type = rest.getOrNull(0)
        val id = rest.getOrNull(1)?.takeIf { code.matches(it) } ?: return link("spotify", generic)
        return when (type) {
            "episode" -> Recognition("spotify", ItemKind.PodcastEpisode, "spotify:episode:$id")
            "track", "album", "show", "playlist", "artist" -> Recognition("spotify", ItemKind.Link, "spotify:$type:$id")
            else -> link("spotify", generic)
        }
    }

    private fun isFeed(path: String): Boolean {
        val lower = path.lowercase().trimEnd('/')
        return lower.endsWith(".rss") ||
            lower.endsWith(".atom") ||
            lower.endsWith("/feed") ||
            (lower.endsWith(".xml") && "feed" in lower)
    }

    private const val APPLE_SHOW = "applepodcasts:show:"
    private const val RSS = "rss"
    private const val WEB = "web"
    private const val PODCAST = "podcast"
}
