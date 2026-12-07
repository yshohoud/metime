package app.metime.core.capture

import app.metime.core.library.model.ItemKind
import kotlin.test.Test
import kotlin.test.assertEquals

/** T022: source, kind and identity key per research.md R4 (FR-008, FR-027). */
class SourceRecognizerTest {
    private fun check(
        url: String,
        source: String,
        kind: ItemKind,
        key: String,
    ) {
        val r = SourceRecognizer.recognize(LinkNormalizer.normalize(url))
        assertEquals(Recognition(source, kind, key), r, url)
    }

    @Test
    fun youtube() {
        val key = "youtube:dQw4w9WgXcQ"
        listOf(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
            "https://m.youtube.com/watch?v=dQw4w9WgXcQ&t=42",
            "https://music.youtube.com/watch?v=dQw4w9WgXcQ",
            "https://youtu.be/dQw4w9WgXcQ?si=abc",
            "https://www.youtube.com/shorts/dQw4w9WgXcQ",
            "https://www.youtube.com/live/dQw4w9WgXcQ",
            "https://www.youtube.com/embed/dQw4w9WgXcQ",
        ).forEach { check(it, "youtube", ItemKind.Video, key) }
        // A channel page is still YouTube, but a link, keyed by its address.
        check("https://www.youtube.com/@RickAstleyYT", "youtube", ItemKind.Link, "https://youtube.com/@RickAstleyYT")
    }

    @Test
    fun youtubePlaylists() {
        val key = "youtube:playlist:PLRqwX-V7Uu6ZiZxtDDRCi6uhfTH4FilpH"
        listOf(
            "https://www.youtube.com/playlist?list=PLRqwX-V7Uu6ZiZxtDDRCi6uhfTH4FilpH",
            // How the YouTube app shares one.
            "https://youtube.com/playlist?list=PLRqwX-V7Uu6ZiZxtDDRCi6uhfTH4FilpH&si=AbCdEf123",
            "https://m.youtube.com/playlist?list=PLRqwX-V7Uu6ZiZxtDDRCi6uhfTH4FilpH",
            "https://music.youtube.com/playlist?list=PLRqwX-V7Uu6ZiZxtDDRCi6uhfTH4FilpH",
        ).forEach { check(it, "youtube", ItemKind.Playlist, key) }
        // A video played from a playlist is the video.
        check(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=PLRqwX-V7Uu6ZiZxtDDRCi6uhfTH4FilpH",
            "youtube",
            ItemKind.Video,
            "youtube:dQw4w9WgXcQ",
        )
        // No list, or one that isn't a list ID, is a plain YouTube link.
        check("https://www.youtube.com/playlist", "youtube", ItemKind.Link, "https://youtube.com/playlist")
        check(
            "https://www.youtube.com/playlist?list=a%3Cb",
            "youtube",
            ItemKind.Link,
            "https://youtube.com/playlist?list=a%3Cb",
        )
    }

    @Test
    fun tiktok() {
        check(
            "https://www.tiktok.com/@scout2015/video/6718335390845095173",
            "tiktok",
            ItemKind.Video,
            "tiktok:6718335390845095173",
        )
        check("https://m.tiktok.com/@a/video/123", "tiktok", ItemKind.Video, "tiktok:123")
        check("https://vm.tiktok.com/ZMh7AbCdE/", "tiktok", ItemKind.Video, "https://vm.tiktok.com/ZMh7AbCdE")
        check("https://vt.tiktok.com/ZSabc/", "tiktok", ItemKind.Video, "https://vt.tiktok.com/ZSabc")
    }

    @Test
    fun instagram() {
        check("https://www.instagram.com/reel/C0aBc/", "instagram", ItemKind.Video, "instagram:C0aBc")
        check("https://www.instagram.com/reels/C0aBc/", "instagram", ItemKind.Video, "instagram:C0aBc")
        check("https://www.instagram.com/p/CUbHfhpswxt/", "instagram", ItemKind.Link, "instagram:CUbHfhpswxt")
    }

    @Test
    fun facebook() {
        check("https://www.facebook.com/watch/?v=123", "facebook", ItemKind.Video, "facebook:video:123")
        check("https://m.facebook.com/watch?v=123", "facebook", ItemKind.Video, "facebook:video:123")
        check("https://www.facebook.com/reel/456", "facebook", ItemKind.Video, "facebook:video:456")
        check("https://www.facebook.com/page/videos/789/", "facebook", ItemKind.Video, "facebook:video:789")
        check("https://fb.watch/abcDEF/", "facebook", ItemKind.Video, "https://fb.watch/abcDEF")
        check("https://www.facebook.com/share/r/1AbC/", "facebook", ItemKind.Video, "https://facebook.com/share/r/1AbC")
        check("https://www.facebook.com/share/v/1AbC/", "facebook", ItemKind.Video, "https://facebook.com/share/v/1AbC")
        check("https://www.facebook.com/share/p/1AbC/", "facebook", ItemKind.Link, "https://facebook.com/share/p/1AbC")
        check(
            "https://www.facebook.com/somepage/posts/999",
            "facebook",
            ItemKind.Link,
            "https://facebook.com/somepage/posts/999",
        )
    }

    @Test
    fun xAndThreads() {
        listOf(
            "https://x.com/jack/status/20",
            "https://twitter.com/jack/status/20",
            "https://mobile.twitter.com/jack/status/20",
        ).forEach { check(it, "x", ItemKind.Link, "x:20") }
        check("https://www.threads.net/@zuck/post/C8H5FiCtESk", "threads", ItemKind.Link, "threads:C8H5FiCtESk")
        check("https://www.threads.com/@zuck/post/C8H5FiCtESk", "threads", ItemKind.Link, "threads:C8H5FiCtESk")
    }

    @Test
    fun spotify() {
        check("https://open.spotify.com/episode/7mak", "spotify", ItemKind.PodcastEpisode, "spotify:episode:7mak")
        check(
            "https://open.spotify.com/intl-de/episode/7mak",
            "spotify",
            ItemKind.PodcastEpisode,
            "spotify:episode:7mak",
        )
        check("https://open.spotify.com/track/4uLU", "spotify", ItemKind.Link, "spotify:track:4uLU")
        check("https://spotify.link/AbCd", "spotify", ItemKind.Link, "https://spotify.link/AbCd")
    }

    @Test
    fun podcasts() {
        check(
            "https://podcasts.apple.com/us/podcast/some-show/id123456?i=1000654321",
            "podcast",
            ItemKind.PodcastEpisode,
            "applepodcasts:1000654321",
        )
        listOf(
            "https://overcast.fm/+AbCd",
            "https://pca.st/episode/abc",
            "https://castbox.fm/episode/x-id1",
            "https://pocketcasts.com/podcast/x/y",
        ).forEach {
            check(
                it,
                "podcast",
                ItemKind.PodcastEpisode,
                LinkNormalizer.identity(LinkNormalizer.normalize(it)),
            )
        }
    }

    /** Feature 005 T064 (research R6, R15): with shows supported, feeds and Apple show links are shows. */
    @Test
    fun showsWhereShowsAreSupported() {
        fun shows(url: String) = SourceRecognizer.recognize(LinkNormalizer.normalize(url), supportsShows = true)
        listOf(
            "https://blog.example/feed",
            "https://blog.example/index.rss",
            "https://blog.example/a.atom",
            "https://blog.example/feed/podcast.xml",
        ).forEach {
            val key = "show:" + LinkNormalizer.identity(LinkNormalizer.normalize(it))
            assertEquals(Recognition("rss", ItemKind.Show, key), shows(it), it)
        }
        assertEquals(
            Recognition("rss", ItemKind.Show, "applepodcasts:show:123456"),
            shows("https://podcasts.apple.com/us/podcast/some-show/id123456"),
        )
        assertEquals(
            Recognition("rss", ItemKind.Show, "applepodcasts:show:123456"),
            shows("https://podcasts.apple.com/gb/podcast/id123456?uo=4"),
        )
        assertEquals("123456", SourceRecognizer.appleShowId("applepodcasts:show:123456"))
        // An episode link stays an episode; other Apple pages stay links.
        assertEquals(
            ItemKind.PodcastEpisode,
            shows("https://podcasts.apple.com/us/podcast/some-show/id123456?i=1000654321").kind,
        )
        assertEquals(ItemKind.Link, shows("https://podcasts.apple.com/us/browse").kind)
        assertEquals(ItemKind.Link, shows("https://podcasts.apple.com/us/podcast/some-show/idabc").kind)
        // Without shows (Android until US6), feeds stay links.
        assertEquals(
            ItemKind.Link,
            SourceRecognizer.recognize(LinkNormalizer.normalize("https://blog.example/feed")).kind,
        )
        assertEquals(
            ItemKind.Link,
            SourceRecognizer
                .recognize(
                    LinkNormalizer.normalize("https://podcasts.apple.com/us/podcast/x/id123456"),
                ).kind,
        )
    }

    @Test
    fun rssAndTheWeb() {
        listOf(
            "https://blog.example/feed",
            "https://blog.example/index.rss",
            "https://blog.example/a.atom",
            "https://blog.example/feed/podcast.xml",
        ).forEach { check(it, "rss", ItemKind.Link, LinkNormalizer.identity(LinkNormalizer.normalize(it))) }
        check("https://www.example.com/articles/a?utm_source=x", "web", ItemKind.Link, "https://example.com/articles/a")
        // Look-alike hosts are not the real sources.
        check(
            "https://youtube.com.evil.example/watch?v=dQw4w9WgXcQ",
            "web",
            ItemKind.Link,
            "https://youtube.com.evil.example/watch?v=dQw4w9WgXcQ",
        )
        check(
            "https://notyoutube.com/watch?v=dQw4w9WgXcQ",
            "web",
            ItemKind.Link,
            "https://notyoutube.com/watch?v=dQw4w9WgXcQ",
        )
    }
}
