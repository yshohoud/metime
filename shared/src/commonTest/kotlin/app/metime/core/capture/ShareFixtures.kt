package app.metime.core.capture

import app.metime.core.library.model.ItemKind

/**
 * Feature 003 T004: how the apps in spec User Story 4 share, as each platform hands it to MeTime.
 * Written from the apps' known share formats; the app matrix (T101) confirms each on real devices
 * and adds every new shape here, so the parser keeps up when an app changes how it shares.
 */
object ShareFixtures {
    data class Fixture(
        val name: String,
        val payload: SharePayload,
        val source: String,
        val kind: ItemKind,
        val identityKey: String,
        /** Another form of the same link (no tracking, the canonical address, another share id): the same item. */
        val otherForm: String,
    )

    val all: List<Fixture> =
        listOf(
            // YouTube: a short link with a share id (si), the video title as the subject on Android.
            Fixture(
                "YouTube video, Android",
                SharePayload(
                    text = "https://youtu.be/dQw4w9WgXcQ?si=Ab12Cd34Ef56Gh78",
                    subject = "Rick Astley - Never Gonna Give You Up",
                    reportedApp = "com.google.android.youtube",
                ),
                "youtube",
                ItemKind.Video,
                "youtube:dQw4w9WgXcQ",
                "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
            ),
            Fixture(
                "YouTube Short, iOS",
                SharePayload(url = "https://youtube.com/shorts/aqz-KE-bpKQ?si=xyz"),
                "youtube",
                ItemKind.Video,
                "youtube:aqz-KE-bpKQ",
                "https://www.youtube.com/watch?v=aqz-KE-bpKQ",
            ),
            // TikTok: a short vm. link, sometimes inside a sentence.
            Fixture(
                "TikTok video, short link in text",
                SharePayload(text = "Check out this video https://vm.tiktok.com/ZMh7AbCdE/"),
                "tiktok",
                ItemKind.Video,
                "https://vm.tiktok.com/ZMh7AbCdE",
                "https://vm.tiktok.com/ZMh7AbCdE",
            ),
            Fixture(
                "TikTok video, full link",
                SharePayload(
                    url =
                        "https://www.tiktok.com/@scout2015/video/6718335390845095173" +
                            "?is_from_webapp=1&sender_device=pc",
                ),
                "tiktok",
                ItemKind.Video,
                "tiktok:6718335390845095173",
                "https://www.tiktok.com/@scout2015/video/6718335390845095173",
            ),
            // Instagram: reels and posts with an igsh share id.
            Fixture(
                "Instagram reel",
                SharePayload(text = "https://www.instagram.com/reel/C0aBcDeFgHi/?igsh=MWx4bWZ6dHE1Ng=="),
                "instagram",
                ItemKind.Video,
                "instagram:C0aBcDeFgHi",
                "https://www.instagram.com/reel/C0aBcDeFgHi/?igsh=ZGlmZmVyZW50c2hhcmU=",
            ),
            Fixture(
                "Instagram post",
                SharePayload(url = "https://www.instagram.com/p/CUbHfhpswxt/?igsh=abc"),
                "instagram",
                ItemKind.Link,
                "instagram:CUbHfhpswxt",
                "https://www.instagram.com/p/CUbHfhpswxt/?igsh=xyz",
            ),
            // Facebook: watch links and the newer /share/ redirect links.
            Fixture(
                "Facebook video",
                SharePayload(text = "https://www.facebook.com/watch/?v=1234567890123456"),
                "facebook",
                ItemKind.Video,
                "facebook:video:1234567890123456",
                "https://www.facebook.com/watch/?v=1234567890123456&mibextid=xyz",
            ),
            Fixture(
                "Facebook reel share link",
                SharePayload(text = "https://www.facebook.com/share/r/1AbCdEfGhI/?mibextid=abc"),
                "facebook",
                ItemKind.Video,
                "https://facebook.com/share/r/1AbCdEfGhI",
                "https://www.facebook.com/share/r/1AbCdEfGhI/",
            ),
            // X: a post link with share tracking (s, t).
            Fixture(
                "X post",
                SharePayload(
                    text = "https://x.com/jack/status/20?s=46&t=AbCdEfGhIjKlMn",
                    reportedApp = "com.twitter.android",
                ),
                "x",
                ItemKind.Link,
                "x:20",
                "https://x.com/jack/status/20?s=20",
            ),
            Fixture(
                "X post, old domain",
                SharePayload(url = "https://twitter.com/jack/status/20"),
                "x",
                ItemKind.Link,
                "x:20",
                "https://twitter.com/jack/status/20?s=21",
            ),
            // Spotify: podcast episodes with a share id, and short links.
            Fixture(
                "Spotify episode",
                SharePayload(text = "https://open.spotify.com/episode/7makk4oTQel546B0PZlDM5?si=1a2b3c4d5e6f7a8b"),
                "spotify",
                ItemKind.PodcastEpisode,
                "spotify:episode:7makk4oTQel546B0PZlDM5",
                "https://open.spotify.com/episode/7makk4oTQel546B0PZlDM5",
            ),
            Fixture(
                "Spotify episode, localised link",
                SharePayload(url = "https://open.spotify.com/intl-de/episode/7makk4oTQel546B0PZlDM5"),
                "spotify",
                ItemKind.PodcastEpisode,
                "spotify:episode:7makk4oTQel546B0PZlDM5",
                "https://open.spotify.com/intl-fr/episode/7makk4oTQel546B0PZlDM5",
            ),
            // Browsers: the page link, with the page title as the subject (Chrome on Android).
            Fixture(
                "Chrome page, Android",
                SharePayload(
                    text = "https://www.example.com/articles/slow-mornings?utm_source=newsletter&utm_medium=email",
                    subject = "Why Slow Mornings Matter",
                    reportedApp = "com.android.chrome",
                ),
                "web",
                ItemKind.Link,
                "https://example.com/articles/slow-mornings",
                "https://example.com/articles/slow-mornings",
            ),
            Fixture(
                "Safari page, iOS",
                SharePayload(url = "https://www.example.com/articles/slow-mornings#comments"),
                "web",
                ItemKind.Link,
                "https://example.com/articles/slow-mornings",
                "https://www.example.com/articles/slow-mornings?utm_campaign=spring",
            ),
        )

    /** Feature 005 T064: shares that become shows where shows are supported (iOS). */
    val shows: List<Fixture> =
        listOf(
            Fixture(
                "Feed address from Safari",
                SharePayload(url = "https://www.blog.example/feed/"),
                "rss",
                ItemKind.Show,
                "show:https://blog.example/feed",
                "https://blog.example/feed",
            ),
            Fixture(
                "Apple Podcasts show, iOS",
                SharePayload(
                    text =
                        "Slow Mornings on Apple Podcasts " +
                            "https://podcasts.apple.com/us/podcast/slow-mornings/id1234567890",
                ),
                "rss",
                ItemKind.Show,
                "applepodcasts:show:1234567890",
                "https://podcasts.apple.com/gb/podcast/slow-mornings/id1234567890",
            ),
        )
}
