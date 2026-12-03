package app.metime.android.open

/**
 * A stand-in for the YouTube embed page speaking the same bridge (contracts/embed-bridge.md), so
 * the viewer is tested without live YouTube (Constitution IX). It reports ready at once, plays when
 * asked, reports its place every 200 ms, reports a pause when asked, and can leave for another
 * page or hold a frame on another origin (sandboxed, like the real player's) that tries to send
 * messages.
 */
object FakePlayer {
    fun page(
        leaveTo: String? = null,
        subframeSaysEnded: Boolean = false,
    ): String {
        val leave = leaveTo?.let { "setTimeout(function(){ location.href = '$it'; }, 600);" } ?: ""
        val frame =
            if (subframeSaysEnded) {
                val ended = "'{&quot;type&quot;:&quot;ended&quot;}'"
                "<iframe sandbox=\"allow-scripts\" srcdoc=\"<script>" +
                    "try{window.metime.postMessage($ended)}catch(e){}" +
                    "try{parent.metime.postMessage($ended)}catch(e){}</script>\"></iframe>"
            } else {
                ""
            }
        return """
            <!doctype html><html><body style="margin:0;background:#000">$frame
            <script>
            var position = 0, timer = null;
            function send(m) { window.metime.postMessage(JSON.stringify(m)); }
            window.metimePlayer = {
              play: function () {
                send({ type: "playing", position: position });
                timer = setInterval(function () { position += 1; send({ type: "position", position: position, duration: 300 }); }, 200);
                $leave
              },
              pause: function () { if (timer) { clearInterval(timer); timer = null; } send({ type: "paused", position: position }); }
            };
            send({ type: "ready", duration: 300 });
            </script></body></html>
            """.trimIndent()
    }
}
