package app.metime.core.shows

import app.cash.sqldelight.coroutines.asFlow
import app.metime.core.capture.CaptureFailure
import app.metime.core.feed.ChangeResult
import app.metime.core.feed.storageWrite
import app.metime.core.library.LibraryConnection
import app.metime.core.library.model.EventType
import app.metime.core.library.model.ItemState
import app.metime.core.logging.coreLog
import app.metime.core.platform.CredentialStoreUnavailable
import app.metime.core.platform.PlatformServices
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withContext

/**
 * Podcasts and blogs followed through their feeds (contracts/shows-api.md `Shows`). Suspend
 * functions run on the library thread or, for parsing, a background one; none blocks the caller.
 */
class Shows internal constructor(
    private val platform: PlatformServices,
    private val dispatcher: CoroutineDispatcher,
    private val connection: () -> LibraryConnection?,
    private val checks: FeedChecks,
) {
    private fun repository(): ShowsRepository? = connection()?.let(::ShowsRepository)

    private fun now(): Long = platform.clock.now().toEpochMilliseconds()

    /**
     * Adds the show at [address], typed or pasted in the app (FR-010–FR-014, research R6). A feed
     * becomes a show with its episodes; a page offers the feeds it announces; an address already
     * in the Library gives the existing show. Nothing is saved unless a feed was read.
     */
    @Throws(Exception::class)
    suspend fun add(
        address: String,
        credentials: Credentials? = null,
    ): AddResult {
        if (!platform.supportsShows) return AddResult.Failed(AddFailure.NOT_A_FEED)
        val parsed =
            when (val result = ShowAddress.parse(address)) {
                ShowAddress.Parsed.NotWebAddress -> return AddResult.Failed(AddFailure.NOT_WEB_ADDRESS)
                ShowAddress.Parsed.Insecure -> return AddResult.Failed(AddFailure.INSECURE)
                is ShowAddress.Parsed.Ok -> result
            }
        return addFeed(parsed.url, credentials ?: parsed.credentials, followPage = true)
    }

    private suspend fun addFeed(
        url: String,
        credentials: Credentials?,
        followPage: Boolean,
    ): AddResult {
        withContext(dispatcher) { repository()?.liveShowFor(url) }?.let { return AddResult.AlreadyThere(it) }
        val body =
            when (val fetched = fetch(url, credentials)) {
                is Fetched.Answer -> fetched.body
                is Fetched.Refused -> return fetched.result
            }
        val read = withContext(Dispatchers.Default) { FeedParser.read(body.bytes, body.finalUrl, body.contentType) }
        return when (read) {
            is FeedParser.Result.Feed -> {
                val feedUrl = FeedUrls.https(body.finalUrl) ?: url
                save(feedUrl, read.feed, body, sameHost(credentials, url, feedUrl))
            }
            is FeedParser.Result.Page ->
                when {
                    read.feeds.isEmpty() -> AddResult.Failed(AddFailure.NOT_A_FEED)
                    // One announced feed: followed straight away (research R6).
                    read.feeds.size == 1 && followPage -> {
                        val feedUrl = read.feeds.single().url
                        addFeed(feedUrl, sameHost(credentials, url, feedUrl), followPage = false)
                    }
                    else -> AddResult.ChooseFeed(read.feeds)
                }
            FeedParser.Result.TooLarge -> AddResult.Failed(AddFailure.TOO_LARGE)
            FeedParser.Result.NotAFeed -> AddResult.Failed(AddFailure.NOT_A_FEED)
        }
    }

    private sealed interface Fetched {
        class Answer(
            val body: FeedResponse.Body,
        ) : Fetched

        class Refused(
            val result: AddResult,
        ) : Fetched
    }

    /** Fetches [url] through the apps' loops; anything but a readable 2xx is the add's answer. */
    private suspend fun fetch(
        url: String,
        credentials: Credentials?,
    ): Fetched {
        val body =
            when (val response = checks.probe(url)) {
                FeedResponse.Offline -> return Fetched.Refused(AddResult.Failed(AddFailure.OFFLINE))
                is FeedResponse.Failure ->
                    return Fetched.Refused(AddResult.Failed(failureOf(FeedAnswers.outcomeOf(response))))
                is FeedResponse.Body -> response
            }
        return when (val outcome = FeedAnswers.outcomeOf(body)) {
            CheckOutcome.OK -> Fetched.Answer(body)
            CheckOutcome.SIGN_IN_FAILED ->
                Fetched.Refused(
                    if (credentials == null) {
                        AddResult.NeedsSignIn(FeedUrls.host(body.finalUrl).orEmpty())
                    } else {
                        AddResult.Failed(AddFailure.SIGN_IN_FAILED)
                    },
                )
            else -> Fetched.Refused(AddResult.Failed(failureOf(outcome)))
        }
    }

    /** Saves the show read from [feedUrl] (a feed reached through a redirect is saved at its final address, FR-014). */
    private suspend fun save(
        feedUrl: String,
        feed: ParsedFeed,
        body: FeedResponse.Body,
        credentials: Credentials?,
    ): AddResult =
        withContext(dispatcher) {
            val repository = repository() ?: return@withContext AddResult.Failed(AddFailure.STORAGE)
            val meta = ShowsRepository.FetchMeta(body.etag, body.lastModified, movedTo = null)
            val created =
                storageWrite(isCorruption, { null }) {
                    repository.create(feedUrl, feed, meta, hasCredentials = credentials != null, now = now())
                } ?: return@withContext AddResult.Failed(AddFailure.STORAGE)
            when (created) {
                is ShowsRepository.CreateResult.AlreadyThere -> AddResult.AlreadyThere(created.itemId)
                is ShowsRepository.CreateResult.Created -> {
                    if (credentials != null) keepCredentials(repository, created.itemId, feedUrl, credentials)
                    coreLog.i { "show added: ${feed.type.raw}, ${feed.items.size} items read" }
                    AddResult.Added(created.itemId)
                }
            }
        }

    /** "Mark all as seen" on the card and the show's screen (FR-004). */
    @Throws(Exception::class)
    suspend fun markAllSeen(itemId: String): ChangeResult =
        change { connection ->
            val db = connection.database
            when {
                db.feedShowQueries.selectById(itemId).executeAsOneOrNull() == null -> ChangeResult.NotFound
                db.feedEpisodeQueries.countNewForShow(itemId).executeAsOne() == 0L -> ChangeResult.Unchanged
                else -> {
                    db.feedEpisodeQueries.markAllSeen(itemId)
                    ShowsRepository(connection).recount(itemId)
                    ChangeResult.Changed
                }
            }
        }

    /**
     * "Mark as finished" and "Mark as not finished" on an episode (FR-032). Either way its place is
     * reset and it's no longer new; finishing records a `finished` event.
     */
    @Throws(Exception::class)
    suspend fun setEpisodeFinished(
        episodeId: String,
        finished: Boolean,
    ): ChangeResult =
        change { connection ->
            val db = connection.database
            val episode = db.feedEpisodeQueries.selectById(episodeId).executeAsOneOrNull()
            val isFinished = episode?.state == ItemState.Finished.raw
            when {
                episode == null -> ChangeResult.NotFound
                isFinished == finished -> ChangeResult.Unchanged
                else -> {
                    val at = now()
                    val state = if (finished) ItemState.Finished else ItemState.Unplayed
                    db.feedEpisodeQueries.setPlayback(state.raw, 0, at, episodeId)
                    if (finished) connection.episodeEvent(episode.show_id, episodeId, EventType.Finished, at)
                    ShowsRepository(connection).recount(episode.show_id)
                    ChangeResult.Changed
                }
            }
        }

    private suspend fun change(block: (LibraryConnection) -> ChangeResult): ChangeResult =
        withContext(dispatcher) {
            val connection = connection() ?: return@withContext ChangeResult.Failed(CaptureFailure.STORAGE_ERROR)
            storageWrite<ChangeResult>(isCorruption, { ChangeResult.Failed(it) }) {
                connection.database.transactionWithResult { block(connection) }
            }
        }

    private val isCorruption: (Throwable) -> Boolean = platform.databaseDrivers::isCorruption

    private fun keepCredentials(
        repository: ShowsRepository,
        itemId: String,
        feedUrl: String,
        credentials: Credentials,
    ) {
        try {
            platform.credentials.put(itemId, FeedUrls.host(feedUrl).orEmpty(), credentials)
        } catch (e: CredentialStoreUnavailable) {
            // The show stays; it asks for a sign-in rather than going on without one (research R5).
            coreLog.w { "Credentials not kept: ${e::class.simpleName}" }
            repository.setSignIn(itemId, needsSignIn = true, hasCredentials = false, now = now())
        }
    }

    private fun failureOf(outcome: CheckOutcome): AddFailure =
        when (outcome) {
            CheckOutcome.NETWORK -> AddFailure.OFFLINE
            CheckOutcome.INSECURE -> AddFailure.INSECURE
            CheckOutcome.GONE -> AddFailure.GONE
            CheckOutcome.TOO_LARGE -> AddFailure.TOO_LARGE
            CheckOutcome.SIGN_IN_FAILED -> AddFailure.SIGN_IN_FAILED
            CheckOutcome.NOT_A_FEED -> AddFailure.NOT_A_FEED
            CheckOutcome.SERVER_ERROR, CheckOutcome.OK, CheckOutcome.NOT_MODIFIED -> AddFailure.SERVER_ERROR
        }

    /** The show for its screen, from the library at once (FR-031); null once it's deleted. */
    @Throws(Exception::class)
    suspend fun show(itemId: String): Show? = withContext(dispatcher) { repository()?.show(itemId) }

    /** A page of episodes in display order (FR-030), [EPISODE_PAGE] at a time. */
    @Throws(Exception::class)
    suspend fun episodes(
        itemId: String,
        offset: Int = 0,
        limit: Int = EPISODE_PAGE,
    ): EpisodePageOfList =
        withContext(dispatcher) {
            repository()?.episodes(itemId, offset, limit.coerceIn(1, EPISODE_PAGE))
                ?: EpisodePageOfList(emptyList(), null)
        }

    /** Emits whenever the show or its episodes change, so its screen reads them again. */
    fun changes(itemId: String): Flow<Unit> {
        val db = connection()?.database ?: return emptyFlow()
        return merge(
            db.feedShowQueries.showScreen(itemId).asFlow(),
            db.feedEpisodeQueries.changeProbe(itemId).asFlow(),
        ).map { }
    }

    companion object {
        const val EPISODE_PAGE = 100
    }
}

/**
 * Credentials go only to the host they were given for (research R5): never to a redirect's or a
 * page's other host.
 */
private fun sameHost(
    credentials: Credentials?,
    givenFor: String,
    sentTo: String,
): Credentials? {
    if (credentials == null || FeedUrls.host(givenFor) == FeedUrls.host(sentTo)) return credentials
    coreLog.i { "Credentials not kept: the feed is on another host" }
    return null
}
