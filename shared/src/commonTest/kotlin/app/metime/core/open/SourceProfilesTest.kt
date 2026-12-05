package app.metime.core.open

import app.metime.core.capture.LinkNormalizer
import app.metime.core.capture.SourceRecognizer
import app.metime.core.library.model.ContentItem
import app.metime.core.open.sources.SourceProfiles
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T004 (research R1, R10): how every source opens is pinned here. A new profile adds rows; changing
 * an existing row is a visible diff, so a new source can't quietly change another's behavior.
 */
class SourceProfilesTest {
    /** Address → (source the recognizer gives, the app "Open in <app>" names, or null). */
    private val rows =
        listOf(
            Row("https://www.youtube.com/watch?v=dQw4w9WgXcQ", "youtube", "YouTube", embed = true),
            Row("https://youtu.be/dQw4w9WgXcQ", "youtube", "YouTube", embed = true),
            Row("https://www.youtube.com/shorts/abcdefghijk", "youtube", "YouTube", embed = true),
            Row("https://www.youtube.com/playlist?list=PL123", "youtube", "YouTube"),
            Row("https://www.tiktok.com/@a/video/7123456789012345678", "tiktok", "TikTok"),
            Row("https://vm.tiktok.com/ZMabc/", "tiktok", "TikTok"),
            Row("https://www.instagram.com/reel/Cabc123/", "instagram", "Instagram"),
            Row("https://www.instagram.com/p/Cabc123/", "instagram", "Instagram"),
            Row("https://www.facebook.com/watch?v=123456", "facebook", "Facebook", embed = true),
            Row("https://www.facebook.com/someone/posts/pfbid0abc", "facebook", "Facebook", embed = true),
            Row("https://x.com/someone/status/1234567890", "x", "X"),
            Row("https://www.threads.net/@a/post/Cabc", "threads", "Threads"),
            Row("https://open.spotify.com/episode/4rOoJ6Egrf8K2IrywzwOMk", "spotify", "Spotify", embed = true),
            Row("https://open.spotify.com/show/4rOoJ6Egrf8K2IrywzwOMk", "spotify", "Spotify"),
            Row("https://podcasts.apple.com/us/podcast/x/id1?i=100", "podcast", null),
            Row("https://example.com/feed", "rss", null),
            Row("https://example.com/article", "web", null),
        )

    private data class Row(
        val url: String,
        val source: String,
        val app: String?,
        /** Opens in the embed viewer (a YouTube video, US2; a Facebook post or video, US3), not the browser. */
        val embed: Boolean = false,
    )

    private fun item(url: String): ContentItem {
        val recognition = SourceRecognizer.recognize(LinkNormalizer.normalize(url))
        return ContentItem(
            id = "00000000-0000-4000-8000-000000000001",
            kind = recognition.kind,
            source = recognition.source,
            url = url,
            identityKey = url,
            localRef = null,
            title = "Title",
            thumbnailUrl = null,
            durationSeconds = null,
            savedAt = 0,
            createdAt = 0,
            updatedAt = 0,
        )
    }

    @Test
    fun everySourceOpensAsPinned() {
        for (row in rows) {
            val item = item(row.url)
            assertEquals(row.source, item.source, row.url)
            val plan = SourceProfiles.forSource(item.source).viewerFor(item, OpenContext(appId = "com.example.test"))
            if (row.embed) {
                val embedded = plan as ViewerPlan.Embedded
                assertEquals(row.url, embedded.url, row.url)
                assertEquals(row.app, embedded.app?.name, row.url)
            } else {
                assertEquals(ViewerPlan.InAppBrowser(row.url, SourceProfiles.forSource(row.source).app), plan, row.url)
                assertEquals(row.app, (plan as ViewerPlan.InAppBrowser).app?.name, row.url)
            }
        }
    }

    @Test
    fun anUnknownSourceOpensLikeAWebLink() {
        for (key in listOf("local_folder", "unknown", "something_newer", "")) {
            assertEquals("web", SourceProfiles.forSource(key).key, key)
        }
        assertEquals("youtube", SourceProfiles.forSource(" YouTube ").key)
    }

    @Test
    fun everyAppCanBeCheckedOnBothPlatforms() {
        val apps = SourceProfiles.apps
        val names = listOf("YouTube", "Facebook", "Instagram", "TikTok", "X", "Threads", "Spotify")
        assertEquals(names, apps.map { it.name })
        for (app in apps) {
            assertTrue(Regex("^[a-z][a-z0-9+.-]*$").matches(app.iosProbeScheme), app.name)
            assertTrue(app.androidPackages.isNotEmpty(), app.name)
            app.androidPackages.forEach { assertTrue(Regex("^[a-z][a-z0-9_]*(\\.[a-z0-9_]+)+$").matches(it), it) }
        }
        assertEquals(apps.size, apps.map { it.id }.toSet().size, "app ids are unique")
        assertEquals(
            SourceProfiles.all.size,
            SourceProfiles.all
                .map { it.key }
                .toSet()
                .size,
            "one profile per source",
        )
    }

    @Test
    fun theAppAddressIsTheItemsOwnAddress() {
        val app = SourceProfiles.forSource("instagram").app!!
        val post = "https://www.instagram.com/p/Cabc123/"
        assertEquals(post, app.addressFor(post, null))
    }

    @Test
    fun youTubeStartsAtThePositionAndReplacesASavedOne() {
        val app = SourceProfiles.forSource("youtube").app!!
        assertEquals("https://youtu.be/abc?t=90", app.addressFor("https://youtu.be/abc", 90))
        assertEquals("https://youtu.be/abc?si=x&t=90", app.addressFor("https://youtu.be/abc?t=95&si=x", 90))
        assertEquals("https://youtu.be/abc", app.addressFor("https://youtu.be/abc?t=95", 0), "a replay starts at 0")
        assertEquals(
            "https://youtu.be/abc?t=95",
            app.addressFor("https://youtu.be/abc?t=95", null),
            "no position known",
        )
        assertEquals("https://example.com/v?x=1&t=5#c?d", app.addressFor("https://example.com/v?x=1#c?d", 5))
    }

    @Test
    fun appsAreGivenHttpsAddresses() {
        val app = SourceProfiles.forSource("instagram").app!!
        assertEquals("https://www.instagram.com/p/C/", app.addressFor("http://www.instagram.com/p/C/", null))
    }

    /** Batch 2 review: an app claims its pages under every host the recognizer accepts for it. */
    @Test
    fun eachAppClaimsItsOwnPagesIncludingShortAndOlderHosts() {
        for (row in rows.filter { it.app != null }) {
            val app = SourceProfiles.forSource(row.source).app!!
            assertTrue(app.claims(row.url), row.url)
        }
        val redirects =
            mapOf(
                "youtube" to
                    listOf("https://m.youtube.com/watch?v=a", "https://music.youtube.com/x", "https://youtu.be/a"),
                "x" to listOf("https://mobile.twitter.com/a/status/1", "https://twitter.com/a", "https://x.com/a"),
                "threads" to listOf("https://www.threads.com/@a/post/C", "https://threads.net/@a"),
                "tiktok" to listOf("https://vm.tiktok.com/ZM/", "https://m.tiktok.com/v/1"),
                "facebook" to listOf("https://m.facebook.com/a", "https://fb.watch/x/"),
                "spotify" to listOf("https://spotify.link/x", "https://open.spotify.com/episode/1"),
            )
        for ((source, urls) in redirects) {
            val app = SourceProfiles.forSource(source).app!!
            urls.forEach { assertTrue(app.claims(it), it) }
        }
        for (app in SourceProfiles.apps) {
            for (other in listOf(
                "https://example.com/a",
                "https://notyoutube.com/x",
                "https://user@evil.com/youtube.com",
            )) {
                assertTrue(!app.claims(other), "${app.name} must not claim $other")
            }
        }
    }
}
