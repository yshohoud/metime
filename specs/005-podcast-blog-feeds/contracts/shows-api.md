# Contract: Shows, episodes and listening (core API to the apps)

**Feature**: [spec.md](../spec.md) | **Plan**: [plan.md](../plan.md) | **Data**: [data-model.md](../data-model.md)

What `AppCore` exposes to both apps for this feature. Swift sees it through SKIE (flows as async
sequences, sealed types as enums). Suspend functions run on the core's library thread; none blocks
the caller. Errors are typed results, never swallowed (Constitution XI).

```kotlin
// AppCore
val shows: Shows
val addLink: AddLink         // "Add item": any link (FR-010, FR-012)
val listening: Listening
val feedChecks: FeedChecks   // apps drive the fetches the core plans (contracts/feed-fetch.md)

interface AddLink {
    /** Follows a show, or saves any other link as sharing does. Text around the link is kept with it. */
    suspend fun add(text: String, credentials: Credentials? = null): AddResult
    /** Saves the link itself, instead of picking a feed or signing in. */
    suspend fun saveLink(text: String): AddResult
}

interface Shows {
    /** Follows the show at an address ("Follow blog or podcast", a picked feed; FR-010–FR-014). */
    suspend fun add(address: String, credentials: Credentials? = null): AddResult

    /** Follows a feed picked from ChooseFeed; credentials go only to the host they were typed for. */
    suspend fun follow(feed: FoundFeed, credentials: Credentials?, givenFor: String): AddResult

    /** The show and its episodes for the show's screen, from the library at once (FR-031). */
    fun show(itemId: String): Flow<ShowScreen?>
    fun episodes(itemId: String): Flow<PagingPage<Episode>>   // pages of 100, FR-030 order

    suspend fun markAllSeen(itemId: String): Outcome
    suspend fun setEpisodeFinished(episodeId: String, finished: Boolean): Outcome   // FR-032

    suspend fun signIn(itemId: String, credentials: Credentials): SignInResult      // checks at once
    suspend fun removeSignIn(itemId: String): Outcome

    /** Sanitised content for the reader (R10). */
    suspend fun page(episodeId: String): EpisodePage?
    suspend fun showNotes(itemId: String): EpisodePage?

    /** Opening a post or file-less episode in the reader or the in-app browser (FR-050). */
    suspend fun openEpisode(episodeId: String): OpenResult   // reuses feature 004's ViewerPlan
}

sealed interface AddResult {
    data class Added(val itemId: String) : AddResult
    data class AlreadyThere(val itemId: String) : AddResult                  // FR-014
    data class LinkSaved(val alreadySaved: Boolean) : AddResult              // not a show (AddLink only)
    data class ChooseFeed(val feeds: List<FoundFeed>) : AddResult            // page announced feeds
    data class NeedsSignIn(val host: String, val address: String) : AddResult // scenario 2.2; go on with follow(address)
    data class Failed(val reason: AddFailure) : AddResult
}
enum class AddFailure { NOT_A_FEED, INSECURE, OFFLINE, SERVER_ERROR, TOO_LARGE, SIGN_IN_FAILED, NOT_WEB_ADDRESS, STORAGE }
data class FoundFeed(val title: String?, val url: String)

class Credentials(val username: String, val password: String)   // toString() never prints them
sealed interface SignInResult { data object Ok; data object Rejected; data class Failed(val reason: AddFailure) }

interface FeedChecks {
    /** Triggers (R11). Each returns at once; work is queued. */
    fun showOpened(itemId: String)
    fun refresh(itemId: String)
    fun libraryShowing(visibleItemIds: Set<String>)   // on or near the screen

    /** The next fetch to perform, if any (apps run up to 4 at once while online). */
    suspend fun next(): FeedFetch?
    /** Hand the fetcher's answer back; the core parses and merges in one transaction. */
    suspend fun complete(fetch: FeedFetch, response: FeedResponse): FeedCheckOutcome
    /** Progress for the show's screen (spinner, "Updated 5 min ago", "Couldn't update"). */
    fun status(itemId: String): Flow<CheckStatus>
}

interface Listening {
    /** Starts or resumes an episode; closes any other session first (FR-044). */
    suspend fun play(episodeId: String): PlayPlan
    val nowPlaying: StateFlow<NowPlaying?>   // for the mini player and lock screen
}

sealed interface PlayPlan {
    data class Stream(
        val session: ListeningSession,
        val mediaUrl: String,              // https
        val kind: MediaKind,               // AUDIO | VIDEO
        val startAtSeconds: Long,          // saved position − 5 s (R8)
        val signInHost: String?,           // credentials may be used for this host only (R5)
        val title: String, val showTitle: String, val artworkUrl: String?,
    ) : PlayPlan
    data class NotPlayable(val reason: NotPlayableReason, val webUrl: String?) : PlayPlan
}

/** Facts from the platform player (R8); the session turns them into state and events. */
interface ListeningSession {
    fun started(atSeconds: Long)
    fun position(seconds: Long, durationSeconds: Long?)   // about once a second while playing
    fun paused(atSeconds: Long)
    fun ended()
    fun failed(kind: PlaybackFailure)                     // NETWORK, UNSUPPORTED, SIGN_IN, GONE
    fun stopped(atSeconds: Long)                          // user closed, or another episode started
    fun markFinished()
}
```

## Platform adapter (new)

```kotlin
interface CredentialStore {          // PlatformServices.credentials
    fun put(showId: String, host: String, credentials: Credentials)
    fun get(showId: String): StoredCredentials?      // host + Credentials
    fun remove(showId: String)
    fun removeAll()                                  // Erase
}
```

Throws only `CredentialStoreUnavailable` (store locked or unusable); the core treats it as "needs
sign-in" and reports it to the user, never as a silent send without credentials.

## Library feed (existing, extended)

`FeedItem.show: ShowSummary?` is set for `ItemKind.Show` (R12). The card's tap opens the show's
screen (`OpenResult.Show(itemId)`, a new case of feature 004's open result, so `OpenCoordinator`
routes it). Card menu actions for shows: "Mark all as seen", "Sign in…" (when `needsSignIn`),
"Delete". Web links whose page announced a feed get "Follow as a blog" (`Shows.add` with the
announced address).

## Platform availability

`Shows`, `Listening` and the share recognition of feeds are switched on per platform by
`PlatformServices.supportsShows` (R15). While it's `false` (Android until User Story 6), shared feed
addresses are saved as links as today and no show UI is shown.
