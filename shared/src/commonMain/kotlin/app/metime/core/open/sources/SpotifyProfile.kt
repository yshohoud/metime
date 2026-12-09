package app.metime.core.open.sources

import app.metime.core.capture.LinkNormalizer
import app.metime.core.capture.SourceRecognizer
import app.metime.core.library.model.ContentItem
import app.metime.core.library.model.ItemState
import app.metime.core.open.EmbedHtml
import app.metime.core.open.EmbedPage
import app.metime.core.open.ExternalApp
import app.metime.core.open.LinkTarget
import app.metime.core.open.OpenContext
import app.metime.core.open.ViewerPlan

/**
 * Spotify: a podcast episode plays in MeTime's embed viewer through Spotify's iFrame API, starting
 * as soon as the viewer is on screen and resuming where the user was (tester's request, 2026-12-02).
 * Following Spotify's Developer Terms, Policy and Design guidelines:
 *
 * - Spotify's own player, loaded from Spotify at run time, unchanged and with nothing over it;
 * - links from it (Spotify's logo, "Open Spotify") go to the Spotify app (Design: Linking to Spotify);
 * - no listening statistics (Developer Policy III.13): MeTime keeps only the episode's place and
 *   state on the device, to resume it, and records no events ([keepsListeningRecord]); the place
 *   expires 30 days after the player last reported it ([app.metime.core.open.PlayerDataExpiry]).
 *
 * Tracks, albums and shows stay on Spotify's site: without Premium, music plays only 30-second
 * previews (Developer Policy IV.1). Whether MeTime needs a Spotify developer account, and its end
 * user terms, are checked before release (docs/roadmap.md).
 */
object SpotifyProfile : SourceProfile {
    override val key = "spotify"
    override val app =
        ExternalApp(
            "spotify",
            "Spotify",
            "spotify",
            listOf("com.spotify.music"),
            setOf("open.spotify.com", "spotify.link"),
        )

    override val keepsListeningRecord = false

    private const val EPISODE = "spotify:episode:"
    private val episodeId = Regex("^[A-Za-z0-9]{22}$")
    private const val API = "https://open.spotify.com"
    private const val API_CDN = "https://embed-cdn.spotifycdn.com"
    private const val END_SECONDS = 5
    private const val UNAVAILABLE_AFTER_MILLIS = 12_000L

    /** An episode is square-ish: Spotify's artwork above its controls. */
    private const val RATIO = 1f

    override fun viewerFor(
        item: ContentItem,
        context: OpenContext,
    ): ViewerPlan {
        val url = checkNotNull(item.url)
        val identity =
            item.identityKey?.takeIf { it.startsWith(EPISODE) }
                ?: SourceRecognizer.recognize(LinkNormalizer.normalize(url)).identityKey
        val id = identity.takeIf { it.startsWith(EPISODE) }?.removePrefix(EPISODE)?.takeIf { episodeId.matches(it) }
        val appId = context.appId.trim().lowercase()
        if (id == null || appId.isEmpty()) return ViewerPlan.InAppBrowser(url, app)
        val start = if (item.state == ItemState.InProgress && !nearTheEnd(item)) item.progressSeconds else 0
        val baseUrl = "https://$appId"
        return ViewerPlan.Embedded(
            page =
                EmbedPage(
                    html = page("$EPISODE$id", start),
                    baseUrl = baseUrl,
                    allowedHosts = setOf(API, API_CDN),
                    linkTarget = LinkTarget.SOURCE_APP_OR_BROWSER,
                    aspectRatio = RATIO,
                    unavailableAfterMillis = UNAVAILABLE_AFTER_MILLIS,
                    keepsCookies = true, // As Spotify sets them; Erase clears them.
                ),
            startAtSeconds = start,
            app = app,
            url = url,
            tracksPlayback = true,
        )
    }

    private fun nearTheEnd(item: ContentItem): Boolean =
        item.durationSeconds?.let { item.progressSeconds >= it - END_SECONDS } ?: false

    /** The page (contracts/embed-bridge.md): Spotify's iFrame API, its player, and the message bridge. */
    private fun page(
        uri: String,
        start: Long,
    ): String {
        // Spotify's script calls eval: without it the player never loads (a black screen).
        val csp = EmbedHtml.csp(scripts = setOf(API, API_CDN), frames = setOf("https:"), allowEval = true)
        return """
            |<!doctype html>
            |<html><head>
            |<meta charset="utf-8">
            |<meta name="viewport" content="width=device-width,initial-scale=1">
            |<meta name="referrer" content="no-referrer">
            |<meta http-equiv="Content-Security-Policy" content="${EmbedHtml.attribute(csp)}">
            |<style>html,body{margin:0;height:100%;background:#000;overflow:hidden}#player,iframe{position:absolute;top:0;left:0;width:100%;height:100%;border:0}</style>
            |</head><body><div id="player"></div>
            |<script>
            |${script(uri, start)}
            |</script>
            |<script src="$API/embed/iframe-api/v1" async></script>
            |</body></html>
            """.trimMargin()
    }

    /**
     * Spotify reports `playback_update` (position and length in milliseconds, paused or not) and no
     * end: the bridge turns those into MeTime's messages, and an end is a stop at (or a jump back to
     * the start from) the last seconds. The saved place is reached with `seek` once playing.
     */
    private fun script(
        uri: String,
        start: Long,
    ): String =
        """
            |(function () {
            |  ${EmbedHtml.SEND_FUNCTION}
            |  var uri = ${EmbedHtml.jsString(uri)};
            |  var start = $start;
            |  var controller = null, ready = false, started = false, playing = false, ended = false;
            |  var seekPending = start > 0, last = 0, lastSent = 0;
            |  window.metimePlayer = {
            |    play: function () {
            |      if (!controller) { return; }
            |      if (!started) { started = true; controller.play(); } else { controller.resume(); }
            |    },
            |    pause: function () { if (controller) { controller.pause(); } },
            |    restart: function () { if (controller) { controller.seek(0); controller.resume(); } }
            |  };
            |  window.onSpotifyIframeApiReady = function (IFrameAPI) {
            |    IFrameAPI.createController(document.getElementById("player"), { uri: uri, width: "100%", height: "100%" }, function (c) {
            |      controller = c;
            |      c.addListener("ready", function () {
            |        if (!ready) { ready = true; send({ type: "ready", duration: 0 }); }
            |      });
            |      c.addListener("playback_update", function (e) {
            |        var d = e.data || {};
            |        if (typeof d.position !== "number" || typeof d.duration !== "number" || d.duration <= 0) { return; }
            |        var position = d.position / 1000, duration = d.duration / 1000;
            |        if (!d.isPaused && seekPending) {
            |          seekPending = false;
            |          if (position < start - 2) { controller.seek(start); return; }
            |        }
            |        var atEnd = position >= duration - 1 || (position < 1 && last >= duration - 3);
            |        if (d.isPaused && playing && atEnd) {
            |          playing = false;
            |          if (!ended) { ended = true; send({ type: "ended" }); }
            |          return;
            |        }
            |        if (!d.isPaused && !d.isBuffering && !playing) {
            |          playing = true;
            |          if (position < duration - 3) { ended = false; }
            |          send({ type: "playing", position: position });
            |        } else if (d.isPaused && playing) {
            |          playing = false;
            |          send({ type: "paused", position: position });
            |        } else if (playing) {
            |          var now = Date.now();
            |          if (now - lastSent >= 2000) { lastSent = now; send({ type: "position", position: position, duration: duration }); }
            |        }
            |        last = position;
            |      });
            |    });
            |  };
            |  setTimeout(function () {
            |    if (!ready) { send({ type: "error", kind: navigator.onLine === false ? "network" : "unavailable" }); }
            |  }, $UNAVAILABLE_AFTER_MILLIS);
            |  window.addEventListener("offline", function () { if (!ready) { send({ type: "error", kind: "network" }); } });
            |})();
        """.trimMargin()
}
