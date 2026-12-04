package app.metime.core.open.sources

import app.metime.core.capture.LinkNormalizer
import app.metime.core.library.model.ContentItem
import app.metime.core.open.EmbedHtml
import app.metime.core.open.EmbedPage
import app.metime.core.open.ExternalApp
import app.metime.core.open.Fallback
import app.metime.core.open.LinkTarget
import app.metime.core.open.OpenContext
import app.metime.core.open.PlayerErrorKind
import app.metime.core.open.ViewerPlan

/**
 * Facebook (User Story 3): a post, video or reel shows in MeTime's embed viewer through Facebook's
 * public plugin pages (`plugins/post.php`, `plugins/video.php`), with no app ID and no sign-in
 * (FR-030). The plugin's content is on Facebook's origin, so MeTime can't see whether Facebook
 * showed the post: the viewer always offers MeTime's in-app browser (where the user can sign in),
 * the Facebook app and the browser (FR-032, research R5). Links inside go to the in-app browser
 * (FR-031). The viewer keeps no cookies and sends no referrer: unlike YouTube, Facebook's public
 * plugin doesn't need the app to identify itself, so it isn't told (FR-051).
 */
object FacebookProfile : SourceProfile {
    override val key = "facebook"
    override val app =
        ExternalApp("facebook", "Facebook", "fb", listOf("com.facebook.katana"), setOf("facebook.com", "fb.watch"))

    private const val HOST = "https://www.facebook.com"
    private const val UNAVAILABLE_AFTER_MILLIS = 8_000L

    override fun viewerFor(
        item: ContentItem,
        context: OpenContext,
    ): ViewerPlan {
        val url = checkNotNull(item.url)
        val appId = context.appId.trim().lowercase()
        // Only a post or video on Facebook itself is embedded; short and share links (not resolved
        // yet), pages, profiles and link shims open in the in-app browser, which follows them.
        val plugin = plugin(url)
        if (appId.isEmpty() || plugin == null) return ViewerPlan.InAppBrowser(url, app)
        // A video starts on its own, as the viewer opened it to watch it (tester's report, 2026-12-02).
        val autoplay = if (plugin == VIDEO) "&autoplay=true" else ""
        val src = "$HOST/plugins/$plugin?href=${encode(url)}&show_text=true&width=500$autoplay"
        val baseUrl = "https://$appId"
        return ViewerPlan.Embedded(
            page =
                EmbedPage(
                    html = page(src, video = plugin == VIDEO),
                    baseUrl = baseUrl,
                    allowedHosts = setOf(HOST),
                    linkTarget = LinkTarget.IN_APP_BROWSER,
                    aspectRatio = null,
                    unavailableAfterMillis = UNAVAILABLE_AFTER_MILLIS,
                ),
            startAtSeconds = 0,
            app = app,
            url = url,
            tracksPlayback = false,
        )
    }

    /** `post.php` or `video.php` for an https post or video address on Facebook's own hosts, else null. */
    private fun plugin(url: String): String? {
        val parts = LinkNormalizer.parse(url) ?: return null
        if (parts.scheme != "https" || parts.userInfo != null || parts.host !in HOSTS) return null
        val segments = parts.path.split('/').filter { it.isNotEmpty() }
        val first = segments.firstOrNull()
        val query = parts.query.associate { it.substringBefore('=') to it.substringAfter('=', "") }
        return when {
            first == "watch" && query["v"]?.all(Char::isDigit) == true -> VIDEO
            first == "reel" && segments.getOrNull(1)?.all(Char::isDigit) == true -> VIDEO
            "videos" in segments -> VIDEO
            "posts" in segments || first in setOf("permalink.php", "story.php", "photo.php", "photo") -> "post.php"
            else -> null
        }
    }

    private val HOSTS = setOf("facebook.com", "www.facebook.com", "m.facebook.com")

    /** MeTime's browser first: there the user can sign in to see posts that aren't public (FR-032). */
    override fun fallbacks(kind: PlayerErrorKind): List<Fallback> {
        val retry = if (kind == PlayerErrorKind.NETWORK) listOf(Fallback.TRY_AGAIN) else emptyList()
        return retry + Fallback.OPEN_IN_APP_BROWSER + Fallback.OPEN_IN_APP + Fallback.OPEN_IN_BROWSER
    }

    /** The post's address as one query value: everything but unreserved characters percent-encoded. */
    internal fun encode(value: String): String =
        buildString {
            for (byte in value.encodeToByteArray()) {
                val char = (byte.toInt() and BYTE).toChar()
                if (char.isLetterOrDigit() && char.code < ASCII || char in "-._~") {
                    append(char)
                } else {
                    append('%').append((byte.toInt() and BYTE).toString(HEX).uppercase().padStart(2, '0'))
                }
            }
        }

    private const val VIDEO = "video.php"

    /**
     * The page (contracts/embed-bridge.md): the plugin frame, `ready` when it loads, `error` if it
     * doesn't. A video reloads when the phone turns, so Facebook lays it out for the new shape
     * (tester's decision, 2026-12-03).
     */
    private fun page(
        src: String,
        video: Boolean,
    ): String {
        val csp = EmbedHtml.csp(scripts = emptySet(), frames = setOf("https:"))
        return """
            |<!doctype html>
            |<html><head>
            |<meta charset="utf-8">
            |<meta name="viewport" content="width=device-width,initial-scale=1">
            |<meta name="referrer" content="no-referrer">
            |<meta http-equiv="Content-Security-Policy" content="${EmbedHtml.attribute(csp)}">
            |<style>html,body{margin:0;background:#fff}#post{display:block;width:100%;height:100vh;border:0}</style>
            |</head><body>
            |<iframe id="post" src="${EmbedHtml.attribute(
            src,
        )}" referrerpolicy="no-referrer" scrolling="yes" allowfullscreen="true"
            |  allow="autoplay; clipboard-write; encrypted-media; picture-in-picture; web-share"></iframe>
            |<script>
            |(function () {
            |  ${EmbedHtml.SEND_FUNCTION}
            |  var frame = document.getElementById("post");
            |  var loaded = false;
            |  frame.addEventListener("load", function () {
            |    loaded = true;
            |    send({ type: "ready" });
            |  });
            |${if (video) RELOAD_ON_TURN else ""}
            |  setTimeout(function () {
            |    if (!loaded) { send({ type: "error", kind: navigator.onLine === false ? "network" : "unavailable" }); }
            |  }, $UNAVAILABLE_AFTER_MILLIS);
            |  window.addEventListener("offline", function () { if (!loaded) { send({ type: "error", kind: "network" }); } });
            |  window.metimePlayer = { play: function () {}, pause: function () {} };
            |})();
            |</script>
            |</body></html>
            """.trimMargin()
    }

    /** Reloads the video when the page turns between portrait and landscape. */
    private const val RELOAD_ON_TURN =
        "  var upright = window.innerHeight >= window.innerWidth;\n" +
            "  window.addEventListener(\"resize\", function () {\n" +
            "    if (window.innerWidth < 1 || window.innerHeight < 1) { return; }\n" +
            "    var now = window.innerHeight >= window.innerWidth;\n" +
            "    if (now !== upright) { upright = now; frame.src = frame.src; }\n" +
            "  });"

    private const val BYTE = 0xFF
    private const val HEX = 16
    private const val ASCII = 128
}
