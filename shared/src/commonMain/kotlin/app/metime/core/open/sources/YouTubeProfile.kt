package app.metime.core.open.sources

import app.metime.core.capture.LinkNormalizer
import app.metime.core.capture.SourceRecognizer
import app.metime.core.library.model.ContentItem
import app.metime.core.library.model.ItemState
import app.metime.core.open.EmbedHtml
import app.metime.core.open.EmbedNotice
import app.metime.core.open.EmbedPage
import app.metime.core.open.ExternalApp
import app.metime.core.open.LinkTarget
import app.metime.core.open.OpenContext
import app.metime.core.open.ViewerPlan

/**
 * YouTube (User Story 2): one video plays in MeTime's embed viewer through YouTube's IFrame Player
 * API on the privacy-enhanced host, following every rule in research R11:
 *
 * - the page's origin, the player's `origin` and so the Referer are `https://<app id>` (R4);
 * - only documented parameters and calls; no CSS or script aimed at the player's frame;
 * - playback starts only when the viewer asks (`metimePlayer.play()`), once it's on screen;
 * - nothing of MeTime's is drawn in the page beside the player, which fills it.
 *
 * Playlists, channels and other pages open in the in-app browser.
 */
object YouTubeProfile : SourceProfile {
    override val key = "youtube"
    override val app =
        ExternalApp(
            "youtube",
            "YouTube",
            "youtube",
            listOf("com.google.android.youtube"),
            setOf("youtube.com", "youtu.be"),
            positionParameter = "t",
        )

    private val videoId = Regex("^[A-Za-z0-9_-]{6,20}$")

    /** FR-026, Developer Policies III.A.1–2. */
    val NOTICE = EmbedNotice("YouTube", "https://www.youtube.com/t/terms", "https://policies.google.com/privacy")
    private const val ID_PREFIX = "youtube:"
    private const val PLAYER_HOST = "https://www.youtube-nocookie.com"
    private const val API_HOST = "https://www.youtube.com"

    override fun viewerFor(
        item: ContentItem,
        context: OpenContext,
    ): ViewerPlan {
        val url = checkNotNull(item.url)
        // The identity feature 003 gave it, or the one its address gives (items added another way).
        val identity =
            item.identityKey?.takeIf { it.startsWith(ID_PREFIX) }
                ?: SourceRecognizer.recognize(LinkNormalizer.normalize(url)).identityKey
        val id = identity.takeIf { it.startsWith(ID_PREFIX) }?.removePrefix(ID_PREFIX)?.takeIf { videoId.matches(it) }
        val appId = context.appId.trim().lowercase()
        // No embed without a video, or without an app ID to identify MeTime to the player (R4).
        if (id == null || appId.isEmpty()) return ViewerPlan.InAppBrowser(url, app)
        val start = if (item.state == ItemState.InProgress && !nearTheEnd(item)) item.progressSeconds else 0
        val baseUrl = "https://$appId"
        val shorts = "/shorts/" in url
        return ViewerPlan.Embedded(
            page =
                EmbedPage(
                    html = page(id, start, baseUrl),
                    baseUrl = baseUrl,
                    allowedHosts = setOf(API_HOST, PLAYER_HOST),
                    linkTarget = LinkTarget.SOURCE_APP_OR_BROWSER,
                    aspectRatio = if (shorts) SHORTS_RATIO else WIDE_RATIO,
                    unavailableAfterMillis = null,
                    notice = NOTICE,
                    keepsCookies = true, // As YouTube sets them (research R11).
                ),
            startAtSeconds = start,
            app = app,
            url = url,
            tracksPlayback = true,
        )
    }

    /** A place within the last seconds would only end at once: it starts over (batch 3 review). */
    private fun nearTheEnd(item: ContentItem): Boolean =
        item.durationSeconds?.let { item.progressSeconds >= it - END_SECONDS } ?: false

    private const val END_SECONDS = 5

    /** The page (contracts/embed-bridge.md): the IFrame API, the player, and the message bridge. */
    private fun page(
        id: String,
        start: Long,
        origin: String,
    ): String {
        // Frames: any https address, so YouTube's own redirects of its player frame (consent, sign-in,
        // checks) are never blocked by MeTime's page (research R11, batch 3 review).
        val csp = EmbedHtml.csp(scripts = setOf(API_HOST, "https://s.ytimg.com"), frames = setOf("https:"))
        return """
            |<!doctype html>
            |<html><head>
            |<meta charset="utf-8">
            |<meta name="viewport" content="width=device-width,initial-scale=1">
            |<meta name="referrer" content="strict-origin-when-cross-origin">
            |<meta http-equiv="Content-Security-Policy" content="${EmbedHtml.attribute(csp)}">
            |<style>html,body{margin:0;height:100%;background:#000;overflow:hidden}#player{position:absolute;top:0;left:0;width:100%;height:100%}</style>
            |</head><body><div id="player"></div>
            |<script>
            |${script(id, start, origin)}
            |</script>
            |<script src="$API_HOST/iframe_api"></script>
            |</body></html>
            """.trimMargin()
    }

    /** The bridge: player events to MeTime's messages, and `metimePlayer` for the viewer's commands. */
    private fun script(
        id: String,
        start: Long,
        origin: String,
    ): String =
        """
            |(function () {
            |  function send(message) {
            |    var text = JSON.stringify(message);
            |    if (window.webkit && window.webkit.messageHandlers && window.webkit.messageHandlers.metime) {
            |      window.webkit.messageHandlers.metime.postMessage(text);
            |    } else if (window.metime && window.metime.postMessage) {
            |      window.metime.postMessage(text);
            |    }
            |  }
            |  var player = null;
            |  var ticking = null;
            |  function tick() { send({ type: "position", position: player.getCurrentTime(), duration: player.getDuration() }); }
            |  window.metimePlayer = {
            |    play: function () { if (player) { player.playVideo(); } },
            |    pause: function () { if (player) { player.pauseVideo(); } },
            |    restart: function () { if (player) { player.seekTo(0, true); player.playVideo(); } }
            |  };
            |  window.onYouTubeIframeAPIReady = function () {
            |    player = new YT.Player("player", {
            |      host: ${EmbedHtml.jsString(PLAYER_HOST)},
            |      videoId: ${EmbedHtml.jsString(id)},
            |      width: "100%",
            |      height: "100%",
            |      playerVars: { playsinline: 1, rel: 0, start: $start, enablejsapi: 1, origin: ${EmbedHtml.jsString(
            origin,
        )} },
            |      events: {
            |        onReady: function () { send({ type: "ready", duration: player.getDuration() }); },
            |        onStateChange: function (event) {
            |          if (event.data === 1) {
            |            send({ type: "playing", position: player.getCurrentTime() });
            |            if (!ticking) { ticking = setInterval(tick, 2000); }
            |          } else if (event.data === 2 || event.data === 0) {
            |            if (ticking) { clearInterval(ticking); ticking = null; }
            |            send(event.data === 0 ? { type: "ended" } : { type: "paused", position: player.getCurrentTime() });
            |          }
            |        },
            |        onError: function (event) {
            |          var code = event.data;
            |          var kind = (code === 101 || code === 150 || code === 152 || code === 153) ? "not_embeddable" :
            |            code === 100 ? "unavailable" : "other";
            |          send({ type: "error", kind: kind });
            |        }
            |      }
            |    });
            |  };
            |  window.addEventListener("offline", function () { send({ type: "error", kind: "network" }); });
            |})();
        """.trimMargin()

    private const val WIDE_RATIO = 16f / 9f
    private const val SHORTS_RATIO = 9f / 16f
}
