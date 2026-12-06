package app.metime.core.open

import app.metime.core.capture.CaptureFailure

/**
 * A source's own app, for "Open in <name>" (data-model.md ExternalApp, research R3, FR-012).
 *
 * @property id stable key, e.g. `instagram`.
 * @property name shown as "Open in <name>"; a brand name, never translated.
 * @property iosProbeScheme used only to check the app is installed; listed in `LSApplicationQueriesSchemes`.
 * @property androidPackages the app's package names (some apps ship one per region); listed in `<queries>`.
 * @property hosts the web hosts (without `www.`) whose links the app claims, including short and
 *   older ones that redirect, so a viewer knows a page belongs to it.
 * @property positionParameter the query parameter that starts a video at a position (YouTube's `t`).
 */
data class ExternalApp(
    val id: String,
    val name: String,
    val iosProbeScheme: String,
    val androidPackages: List<String>,
    val hosts: Set<String>,
    val positionParameter: String? = null,
) {
    /** Whether [url]'s page belongs to this app (its own or a subdomain of its hosts). */
    fun claims(url: String): Boolean {
        val host =
            url
                .substringAfter("://", "")
                .substringBefore('/')
                .substringBefore('?')
                .substringBefore('#')
                .substringAfterLast('@')
                .substringBefore(':')
                .lowercase()
                .removePrefix("www.")
        return host.isNotEmpty() && hosts.any { host == it || host.endsWith(".$it") }
    }

    /**
     * The https address the app opens: the item's own address (http upgraded, since apps only take
     * https links), starting at [positionSeconds] where the app supports it. A saved start position is
     * replaced, or removed for a position of 0.
     */
    fun addressFor(
        url: String,
        positionSeconds: Long?,
    ): String {
        val https = if (url.startsWith("http://", ignoreCase = true)) "https://" + url.substring(HTTP.length) else url
        val parameter = positionParameter
        if (parameter == null || positionSeconds == null) return https
        val fragment = https.substringAfter('#', "").let { if (it.isEmpty()) "" else "#$it" }
        val base = https.substringBefore('#')
        val kept =
            base
                .substringAfter('?', "")
                .split('&')
                .filter { it.isNotEmpty() && it.substringBefore('=') != parameter }
        val query = if (positionSeconds > 0) kept + "$parameter=$positionSeconds" else kept
        val path = base.substringBefore('?')
        return (if (query.isEmpty()) path else "$path?${query.joinToString("&")}") + fragment
    }

    private companion object {
        const val HTTP = "http://"
    }
}

/** Where links tapped inside an embed go (data-model.md EmbedPage.linkTarget). */
enum class LinkTarget {
    /** The source's app when installed, otherwise the device's browser (YouTube's rule, research R11). */
    SOURCE_APP_OR_BROWSER,

    /** MeTime's in-app browser (FR-031). */
    IN_APP_BROWSER,
}

/**
 * A page the core built for the generic embed viewer (data-model.md EmbedPage,
 * contracts/embed-bridge.md). The viewers never know which source it's for.
 */
data class EmbedPage(
    val html: String,
    /** The page's origin, `https://<app id>` lowercased (research R4). */
    val baseUrl: String,
    /** Hosts MeTime's own page may load scripts and frames from (its CSP only; never inside the player). */
    val allowedHosts: Set<String>,
    val linkTarget: LinkTarget,
    /** Width ÷ height, or null to fit the content. */
    val aspectRatio: Float?,
    /** No `ready` within this time means the content can't be shown here (Facebook). */
    val unavailableAfterMillis: Long?,
    /** A notice the user accepts once before the first play, when the source's terms require it. */
    val notice: EmbedNotice? = null,
    /**
     * Whether the player keeps its cookies (as its source sets them; Erase clears them). Off, the
     * viewer keeps none (Facebook's post viewer, which needs none, FR-051).
     */
    val keepsCookies: Boolean = false,
)

/**
 * The one-time notice before a source's player is first used (FR-026; YouTube Developer Policies
 * III.A): the service's name and links to its terms and Google's privacy policy.
 */
data class EmbedNotice(
    val service: String,
    val termsUrl: String,
    val privacyUrl: String,
)

/** How an item opens (data-model.md ViewerPlan), chosen by its source profile. */
sealed interface ViewerPlan {
    /** The platform's own in-app browser (research R2). */
    data class InAppBrowser(
        val url: String,
        val app: ExternalApp?,
    ) : ViewerPlan

    /** The generic embed viewer showing a page the core built. */
    data class Embedded(
        val page: EmbedPage,
        val startAtSeconds: Long,
        val app: ExternalApp?,
        /** The item's own address, for "Open in browser" and the app. */
        val url: String,
        /** True when the page reports playback (a player); false for posts. */
        val tracksPlayback: Boolean,
    ) : ViewerPlan

    data class NotOpenable(
        val reason: NotOpenableReason,
    ) : ViewerPlan
}

enum class NotOpenableReason {
    /** Not an `http`/`https` address with a host and no credentials (FR-003). */
    NOT_A_WEB_ADDRESS,

    /** A file from the user's folders; opening them comes with local folders. */
    LOCAL_FILE_NOT_SUPPORTED_YET,

    /** The item is marked unavailable; the card explains why (002 FR-014). */
    UNAVAILABLE,
}

/** What happened when the user opened an item (contracts/open-api.md). */
sealed interface OpenResult {
    data class Opened(
        val session: ViewingSession,
    ) : OpenResult

    /** A viewer for this item is already open: bring it forward; nothing was recorded. */
    data class Reopened(
        val session: ViewingSession,
    ) : OpenResult

    data class NotOpenable(
        val reason: NotOpenableReason,
    ) : OpenResult

    /** A podcast or blog (feature 005): the app shows its screen; nothing is recorded until an episode plays. */
    data class Show(
        val itemId: String,
    ) : OpenResult

    /** Deleted, or never existed. */
    data object NotFound : OpenResult

    /** The library couldn't record the opening: a message, no viewer. */
    data class Failed(
        val reason: CaptureFailure,
    ) : OpenResult
}

/** What the viewer should show after a player message (contracts/open-api.md). */
sealed interface ViewerUpdate {
    data object None : ViewerUpdate

    /** The content can't be shown here: show the message and these fallbacks, in this order. */
    data class CantShow(
        val kind: PlayerErrorKind,
        val fallbacks: List<Fallback>,
    ) : ViewerUpdate

    /** Played to the end; the item is finished. */
    data object Finished : ViewerUpdate

    /** The player is ready: the viewer starts playback now if it's on screen (YouTube autoplay rule). */
    data object Ready : ViewerUpdate
}

enum class Fallback {
    TRY_AGAIN,
    OPEN_IN_APP_BROWSER,

    /** The source's app when installed, otherwise its site in the browser (FR-025). */
    OPEN_IN_APP,
    OPEN_IN_BROWSER,
}

enum class PlayerErrorKind {
    NOT_EMBEDDABLE,
    UNAVAILABLE,
    NETWORK,
    OTHER,
}

/** What a profile needs to know besides the item. */
data class OpenContext(
    /** The app's own ID (research R4). */
    val appId: String,
)
