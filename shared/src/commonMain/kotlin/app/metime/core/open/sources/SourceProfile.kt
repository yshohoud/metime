package app.metime.core.open.sources

import app.metime.core.library.model.ContentItem
import app.metime.core.open.ExternalApp
import app.metime.core.open.Fallback
import app.metime.core.open.OpenContext
import app.metime.core.open.PlayerErrorKind
import app.metime.core.open.ViewerPlan

/**
 * Everything MeTime knows about opening items from one source (research R1). Adding a source is
 * one profile registered in [SourceProfiles.all]; the apps' viewers never name a source.
 */
interface SourceProfile {
    /** The `content_item.source` value this profile handles. */
    val key: String

    /** The source's own app, for "Open in <app>". */
    val app: ExternalApp?

    /**
     * Whether MeTime records opening, time spent and finishing its items as events (for Insights).
     * Off for a source whose terms forbid listening statistics (Spotify Developer Policy III.13):
     * its items keep only their own place and state, to resume them.
     */
    val keepsListeningRecord: Boolean get() = true

    /** How [item] opens. Pure: no I/O, no clock. The item's address is already known to be a web address. */
    fun viewerFor(
        item: ContentItem,
        context: OpenContext,
    ): ViewerPlan = ViewerPlan.InAppBrowser(checkNotNull(item.url), app)

    /** What an embed viewer offers when it can't show the item, in order (FR-007). */
    fun fallbacks(kind: PlayerErrorKind): List<Fallback> {
        val retry =
            if (kind == PlayerErrorKind.NETWORK ||
                kind == PlayerErrorKind.OTHER
            ) {
                listOf(Fallback.TRY_AGAIN)
            } else {
                emptyList()
            }
        return retry + Fallback.OPEN_IN_APP + Fallback.OPEN_IN_BROWSER
    }
}

/** The registry of source profiles (research R1). */
object SourceProfiles {
    /** Every profile, one per source key. Unknown sources use [WebProfile]. */
    val all: List<SourceProfile> =
        listOf(
            YouTubeProfile,
            FacebookProfile,
            InstagramProfile,
            TikTokProfile,
            XProfile,
            ThreadsProfile,
            SpotifyProfile,
            WebProfile,
        )

    private val byKey = all.associateBy { it.key }

    /** Every app "Open in <app>" can name; the apps' declarations tests check each is declared (research R10). */
    val apps: List<ExternalApp> = all.mapNotNull { it.app }

    fun forSource(source: String): SourceProfile = byKey[source.trim().lowercase()] ?: WebProfile
}
