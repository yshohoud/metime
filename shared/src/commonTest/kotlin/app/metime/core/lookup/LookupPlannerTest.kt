package app.metime.core.lookup

import app.metime.core.library.model.ItemKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T028: which places are asked, in what order, exactly as contracts/details-lookup.md says. */
class LookupPlannerTest {
    private val ios = LookupPlanner(hasSystemPreview = true)
    private val android = LookupPlanner(hasSystemPreview = false)

    private fun target(
        source: String,
        url: String,
        key: String,
        kind: ItemKind = ItemKind.Link,
    ) = LookupPlanner.Target("00000000-0000-4000-8000-000000000001", source, kind, url, key)

    @Test
    fun stepsComeInOrderAndOnlyWhereTheyExist() {
        val youtube = target("youtube", "https://youtu.be/dQw4w9WgXcQ", "youtube:dQw4w9WgXcQ", ItemKind.Video)
        assertEquals(
            listOf(LookupStep.SOURCE_DETAILS, LookupStep.SYSTEM_LINK_PREVIEW, LookupStep.OWN_PAGE),
            ios.steps(youtube),
        )
        assertEquals(listOf(LookupStep.SOURCE_DETAILS, LookupStep.OWN_PAGE), android.steps(youtube))
        val web = target("web", "https://example.com/a", "https://example.com/a")
        assertEquals(listOf(LookupStep.OWN_PAGE), android.steps(web))
    }

    @Test
    fun sourceRequestsMatchTheContract() {
        fun url(t: LookupPlanner.Target) = android.request(t, LookupStep.SOURCE_DETAILS, 1)!!
        val yt = url(target("youtube", "https://youtu.be/dQw4w9WgXcQ", "youtube:dQw4w9WgXcQ", ItemKind.Video))
        assertEquals("https://www.youtube.com/oembed?url=https%3A%2F%2Fyoutu.be%2FdQw4w9WgXcQ&format=json", yt.url)
        assertEquals(256L * 1024, yt.maxBytes)
        // A playlist asks YouTube's oEmbed too: its title, channel and first video's picture.
        val playlist =
            target(
                "youtube",
                "https://youtube.com/playlist?list=PLRqwX-V7Uu6ZiZxtDDRCi6uhfTH4FilpH",
                "youtube:playlist:PLRqwX-V7Uu6ZiZxtDDRCi6uhfTH4FilpH",
                ItemKind.Playlist,
            )
        assertEquals(
            "https://www.youtube.com/oembed?url=https%3A%2F%2Fyoutube.com%2Fplaylist%3Flist%3D" +
                "PLRqwX-V7Uu6ZiZxtDDRCi6uhfTH4FilpH&format=json",
            url(playlist).url,
        )
        assertEquals(
            "https://www.tiktok.com/oembed?url=https%3A%2F%2Fwww.tiktok.com%2F%40a%2Fvideo%2F1",
            url(target("tiktok", "https://www.tiktok.com/@a/video/1", "tiktok:1", ItemKind.Video)).url,
        )
        assertEquals(
            "https://open.spotify.com/oembed?url=https%3A%2F%2Fopen.spotify.com%2Fepisode%2Fx",
            url(
                target("spotify", "https://open.spotify.com/episode/x", "spotify:episode:x", ItemKind.PodcastEpisode),
            ).url,
        )
        val ig = url(target("instagram", "https://www.instagram.com/reel/C0a/", "instagram:C0a", ItemKind.Video))
        assertEquals("https://www.instagram.com/reel/C0a/embed/captioned/", ig.url)
        assertEquals(1024L * 1024, ig.maxBytes)
        assertEquals(
            "https://www.instagram.com/p/CUb/embed/captioned/",
            url(target("instagram", "https://www.instagram.com/p/CUb/", "instagram:CUb")).url,
        )
        assertEquals(
            "https://www.facebook.com/plugins/video.php?href=https%3A%2F%2Fwww.facebook.com%2Fwatch%2F%3Fv%3D1",
            url(target("facebook", "https://www.facebook.com/watch/?v=1", "facebook:video:1", ItemKind.Video)).url,
        )
        assertEquals(
            "https://www.threads.com/@zuck/post/C8H/embed",
            url(target("threads", "https://www.threads.net/@zuck/post/C8H", "threads:C8H")).url,
        )
        val x = url(target("x", "https://x.com/jack/status/20", "x:20"))
        assertTrue(x.url.startsWith("https://cdn.syndication.twimg.com/tweet-result?id=20&token="), x.url)
        assertTrue(Regex("token=[0-9a-z]+&lang=").containsMatchIn(x.url), x.url)
    }

    @Test
    fun withoutAnIdentitySourceStepsAreSkipped() {
        // A short link not yet resolved: nothing to ask the source about.
        val short = target("tiktok", "https://vm.tiktok.com/ZM/", "https://vm.tiktok.com/ZM", ItemKind.Video)
        assertNull(android.request(short, LookupStep.SOURCE_DETAILS, 1))
        assertEquals(listOf(LookupStep.OWN_PAGE), android.steps(short))
    }

    @Test
    fun ownPageAndSystemPreviewRequests() {
        val page =
            android.request(
                target("web", "http://example.com/a", "https://example.com/a"),
                LookupStep.OWN_PAGE,
                2,
            )!!
        assertEquals("https://example.com/a", page.url, "http is asked for as https")
        assertEquals(2L * 1024 * 1024, page.maxBytes)
        assertEquals(2, page.attempt)
        val preview =
            ios.request(
                target("web", "https://example.com/a", "https://example.com/a"),
                LookupStep.SYSTEM_LINK_PREVIEW,
                1,
            )!!
        assertEquals("https://example.com/a", preview.url)
        assertNull(android.request(target("web", "https://example.com/a", "k"), LookupStep.SYSTEM_LINK_PREVIEW, 1))
    }

    /** Signed-out requests to Facebook's mobile site get a login page; www gives the post's tags. */
    @Test
    fun facebookMobileLinksAreAskedForOnWww() {
        val page =
            android.request(
                target(
                    "facebook",
                    "https://m.facebook.com/groups/a/posts/1",
                    "https://m.facebook.com/groups/a/posts/1",
                ),
                LookupStep.OWN_PAGE,
                1,
            )!!
        assertEquals("https://www.facebook.com/groups/a/posts/1", page.url)
        val plain =
            android.request(
                target("facebook", "https://facebook.com/groups/a/posts/1", "https://facebook.com/groups/a/posts/1"),
                LookupStep.OWN_PAGE,
                1,
            )!!
        assertEquals("https://www.facebook.com/groups/a/posts/1", plain.url)
        val other = android.request(target("web", "https://m.example.com/a", "k"), LookupStep.OWN_PAGE, 1)!!
        assertEquals("https://m.example.com/a", other.url, "only Facebook's hosts change")
    }

    @Test
    fun pictureRequests() {
        val picture = android.pictureRequest("00000000-0000-4000-8000-000000000001", "http://cdn.example/p.jpg", 1)
        assertEquals(LookupStep.KEEP_PICTURE, picture.step)
        assertEquals("https://cdn.example/p.jpg", picture.url)
        assertEquals(5L * 1024 * 1024, picture.maxBytes)
        assertTrue(picture.accept.startsWith("image/"))
    }
}
