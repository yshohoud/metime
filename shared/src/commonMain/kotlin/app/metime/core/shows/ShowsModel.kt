package app.metime.core.shows

import app.metime.core.library.model.ItemState

/** What a show is (data-model.md feed_show.show_type): decided by its feed (contracts/feed-format.md). */
enum class ShowType(
    val raw: String,
) {
    PODCAST("podcast"),
    BLOG("blog"),

    /** Before the first successful read. */
    PENDING("pending"),
    ;

    companion object {
        /** A value from a newer version reads as [PENDING]: shown, never misread as a podcast. */
        fun from(raw: String?): ShowType = entries.firstOrNull { it.raw == raw } ?: PENDING
    }
}

/** How a show's last check went (data-model.md feed_show.last_outcome). Logged by name, never with an address. */
enum class CheckOutcome(
    val raw: String,
) {
    OK("ok"),
    NOT_MODIFIED("not_modified"),
    SIGN_IN_FAILED("sign_in_failed"),
    NOT_A_FEED("not_a_feed"),
    GONE("gone"),
    SERVER_ERROR("server_error"),
    NETWORK("network"),
    TOO_LARGE("too_large"),
    INSECURE("insecure"),
    ;

    val isFailure: Boolean get() = this != OK && this != NOT_MODIFIED

    companion object {
        fun from(raw: String?): CheckOutcome? = entries.firstOrNull { it.raw == raw }
    }
}

/** An episode's file (data-model.md feed_episode.media_type). */
enum class MediaKind(
    val raw: String,
) {
    AUDIO("audio"),
    VIDEO("video"),

    /** A file MeTime can't play (a PDF, an unknown type). */
    OTHER("other"),
    ;

    companion object {
        fun from(raw: String?): MediaKind? = entries.firstOrNull { it.raw == raw }
    }
}

/** What a Library card shows about a show (research R12). */
data class ShowSummary(
    val type: ShowType,
    val episodeCount: Int,
    val newCount: Int,
    val needsSignIn: Boolean,
    val lastCheckFailed: Boolean,
    /** With [needsSignIn]: the stored sign-in was turned down ("Sign-in failed", FR-022). */
    val hasCredentials: Boolean = false,
)

/** A show for its screen (contracts/shows-api.md). */
data class Show(
    val itemId: String,
    val type: ShowType,
    val title: String,
    val author: String?,
    /** Sanitised HTML (research R10); [descriptionText] is the same as plain text. */
    val descriptionHtml: String?,
    val descriptionText: String?,
    val webUrl: String?,
    val artworkUrl: String?,
    /** The picture kept with the show's item, a file path, when there is one. */
    val keptPicturePath: String?,
    val feedHost: String,
    val episodeCount: Int,
    val newCount: Int,
    val needsSignIn: Boolean,
    val hasCredentials: Boolean,
    val lastCheckedAt: Long?,
    val lastSuccessAt: Long?,
    val lastOutcome: CheckOutcome?,
    /** The feed has more untouched episodes than the 1,000 kept (research R7). */
    val olderNotKept: Boolean,
)

/** One episode or post in a show's list. */
data class Episode(
    val id: String,
    val showId: String,
    val title: String,
    /** Plain text, at most 300 characters. */
    val summary: String?,
    val publishedAt: Long?,
    val durationSeconds: Long?,
    val media: MediaKind?,
    val webUrl: String?,
    val artworkUrl: String?,
    val state: ItemState,
    val progressSeconds: Long,
    val isNew: Boolean,
    /** False once the feed no longer lists it; kept because it was used (FR-061). */
    val inFeed: Boolean,
    /** The feed gave the full text (not only a summary). */
    val contentIsFull: Boolean,
    val hasContent: Boolean,
) {
    val isPlayable: Boolean get() = media == MediaKind.AUDIO || media == MediaKind.VIDEO
}

/** A post or show notes for the reader (research R10). */
data class EpisodePage(
    val title: String,
    /** A full HTML document from [ReaderTemplate], with its CSP. */
    val html: String,
    /** False when the feed gave only a summary: the reader offers the full post on the web. */
    val isFull: Boolean,
    val webUrl: String?,
) {
    override fun toString(): String = "EpisodePage(isFull=$isFull)"
}

/** How a post or a file-less episode opens (FR-050). A playable episode is played instead. */
sealed interface EpisodeOpenResult {
    /** MeTime's reader, from the feed's text; [session] records the reading. */
    data class Reader(
        val page: EpisodePage,
        val session: ReadingSession,
    ) : EpisodeOpenResult {
        override fun toString(): String = "Reader"
    }

    /** The episode's own web page, in the in-app browser (feature 004). */
    data class Browser(
        val url: String,
    ) : EpisodeOpenResult {
        override fun toString(): String = "Browser"
    }

    /** Nothing to show: a podcast's playable episode (played instead), or one with neither text nor page. */
    data object NotOpenable : EpisodeOpenResult

    data object NotFound : EpisodeOpenResult
}

/** A page of episodes in display order (FR-030). */
data class EpisodePageOfList(
    val episodes: List<Episode>,
    /** The offset of the next page, or null at the end. */
    val nextOffset: Int?,
)

/** A username and password. Never printed, logged or stored outside the platform's secure store. */
class Credentials(
    val username: String,
    val password: String,
) {
    override fun toString(): String = "Credentials(…)"

    override fun equals(other: Any?): Boolean =
        other is Credentials && other.username == username && other.password == password

    override fun hashCode(): Int = username.hashCode() * HASH_PRIME + password.hashCode()

    private companion object {
        const val HASH_PRIME = 31
    }
}

/** Credentials and the host they may be sent to (research R5). */
class StoredCredentials(
    val host: String,
    val credentials: Credentials,
) {
    override fun toString(): String = "StoredCredentials(…)"
}

/** Adding a show (contracts/shows-api.md, FR-010–FR-014). */
sealed interface AddResult {
    data class Added(
        val itemId: String,
    ) : AddResult

    data class AlreadyThere(
        val itemId: String,
    ) : AddResult

    /** The link isn't a show: it was saved to the Library as sharing saves it, or was already there (FR-012). */
    data class LinkSaved(
        val alreadySaved: Boolean,
    ) : AddResult

    /** The address was a page that announced these feeds (research R6). */
    data class ChooseFeed(
        val feeds: List<FoundFeed>,
    ) : AddResult

    /**
     * The server asked for a username and password (scenario 2.2). [address] is what asked, which may
     * be a feed the pasted page announced: go on with [Shows.follow] there, not with the page.
     */
    data class NeedsSignIn(
        val host: String,
        val address: String,
    ) : AddResult

    data class Failed(
        val reason: AddFailure,
    ) : AddResult
}

enum class AddFailure {
    NOT_A_FEED,
    INSECURE,
    OFFLINE,
    SERVER_ERROR,
    TOO_LARGE,
    SIGN_IN_FAILED,
    NOT_WEB_ADDRESS,
    GONE,
    STORAGE,
}

data class FoundFeed(
    val title: String?,
    val url: String,
)

/** Signing in to a show (scenario 2.3). */
sealed interface SignInResult {
    data object Ok : SignInResult

    /** The server turned the username and password down. */
    data object Rejected : SignInResult

    data class Failed(
        val reason: AddFailure,
    ) : SignInResult
}

/** The outcome of a change to a show or an episode. */
enum class ShowChange { CHANGED, NOT_FOUND, FAILED }

/** A show's check, for its screen (FR-031, FR-062). */
sealed interface CheckStatus {
    data object Idle : CheckStatus

    data object Checking : CheckStatus

    data class Done(
        val outcome: CheckOutcome,
        val at: Long,
    ) : CheckStatus
}

/** What a feed check did (contracts/shows-api.md). */
data class FeedCheckOutcome(
    val outcome: CheckOutcome,
    /** Episodes added by this check. */
    val added: Int = 0,
    /** A follow-up request in the same check (a sign-in retry, an Apple lookup's feed), or null. */
    val next: FeedFetch? = null,
)

/** A request for the app's fetcher (contracts/feed-fetch.md F1–F3, F8). */
data class FeedFetch(
    val showId: String,
    /** https only. */
    val url: String,
    val purpose: FetchPurpose,
    val maxBytes: Long,
    val accept: String,
    val ifNoneMatch: String? = null,
    val ifModifiedSince: String? = null,
    /** Set only for a retry after the feed's own host challenged (F8). Never logged. */
    val authorization: String? = null,
    /** The host [authorization] may be sent to; the fetcher drops the header for any other host. */
    val authorizationHost: String? = null,
    /** 0 for the first request of a check, 1 for its sign-in retry. */
    val attempt: Int = 0,
    /** The check this request belongs to, so a late answer to an earlier check changes nothing. */
    val checkId: Long = 0,
) {
    override fun toString(): String = "FeedFetch($purpose, attempt $attempt)"
}

enum class FetchPurpose {
    /** F1: the feed. */
    FEED,

    /** F3: Apple's public lookup for an Apple Podcasts show link. */
    APPLE_LOOKUP,
}

/** What the fetcher got back for a [FeedFetch] (contracts/feed-fetch.md "Returned to the core"). */
sealed interface FeedResponse {
    class Body(
        val finalUrl: String,
        val status: Int,
        val contentType: String?,
        val etag: String?,
        val lastModified: String?,
        val wwwAuthenticate: List<String>,
        /** True when every redirect followed was permanent (301/308). */
        val permanentRedirect: Boolean,
        val bytes: ByteArray,
        val truncated: Boolean,
    ) : FeedResponse

    /** No connection: nothing was learned, nothing changes. */
    data object Offline : FeedResponse

    data class Failure(
        val kind: FeedFetchFailure,
    ) : FeedResponse
}

enum class FeedFetchFailure {
    TIMEOUT,
    NETWORK,

    /** A redirect to http, to a private host, or more than five. */
    BLOCKED_REDIRECT,

    /** The address isn't https (or not allowed). */
    INSECURE,
}

/** Feed and media addresses a debug build or test keeps as given, http included (a local test server). */
fun interface TestFeedAddresses {
    fun allows(address: String): Boolean
}

/** Why an episode can't play (contracts/shows-api.md PlayPlan.NotPlayable). */
enum class NotPlayableReason {
    NO_FILE,
    UNSUPPORTED,
    NOT_FOUND,
    STORAGE,
}

/** What the player reports went wrong (R8). */
enum class PlaybackFailure { NETWORK, UNSUPPORTED, SIGN_IN, GONE }

/** What a feed said, after reading (contracts/feed-format.md), before merging. */
data class ParsedFeed(
    val type: ShowType,
    val title: String?,
    val author: String?,
    /** Sanitised HTML. */
    val description: String?,
    val webUrl: String?,
    val artworkUrl: String?,
    /** `itunes:new-feed-url`: the feed moved (FR-063). */
    val newFeedUrl: String?,
    val items: List<ParsedItem>,
    /** The XML broke after some items: what's missing may still be in the feed (T076 review). */
    val partial: Boolean = false,
)

/** One item of a feed, validated and sanitised (data-model.md feed_episode). */
data class ParsedItem(
    val key: String,
    val title: String,
    /** Plain text, at most 300 characters. */
    val summary: String?,
    /** Sanitised HTML, at most 512 KB. */
    val content: String?,
    val contentIsFull: Boolean,
    val publishedAt: Long?,
    val durationSeconds: Long?,
    val mediaUrl: String?,
    val mediaKind: MediaKind?,
    val mediaMime: String?,
    val webUrl: String?,
    val artworkUrl: String?,
)
