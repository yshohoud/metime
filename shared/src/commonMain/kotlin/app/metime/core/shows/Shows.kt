package app.metime.core.shows

import app.cash.sqldelight.coroutines.asFlow
import app.metime.core.capture.CaptureFailure
import app.metime.core.capture.LinkNormalizer
import app.metime.core.capture.LinkScope
import app.metime.core.capture.SourceRecognizer
import app.metime.core.feed.ChangeResult
import app.metime.core.feed.storageWrite
import app.metime.core.library.LibraryConnection
import app.metime.core.library.model.EventType
import app.metime.core.library.model.ItemState
import app.metime.core.logging.coreLog
import app.metime.core.lookup.Html
import app.metime.core.platform.CredentialStoreUnavailable
import app.metime.core.platform.PlatformServices
import app.metime.db.Feed_episode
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
@Suppress("TooManyFunctions") // The contract's Shows API (contracts/shows-api.md) and its private steps, in one owner.
class Shows internal constructor(
    private val platform: PlatformServices,
    private val dispatcher: CoroutineDispatcher,
    private val connection: () -> LibraryConnection?,
    private val checks: FeedChecks,
    /** Called on the library thread: closes the playing session of an episode marked from its list. */
    private val closeLiveSession: (episodeId: String) -> Unit = {},
) {
    private fun repository(): ShowsRepository? = connection()?.let(::ShowsRepository)

    /** Feature 006: called on the library thread before a post or episode page opens (a playlist stops, FR-048). */
    internal var beforeOpen: (episodeId: String) -> Unit = {}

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
    ): AddResult = addAt(address, credentials, anyPage = true)

    /**
     * [add] for a link that may not be a show ("Add item"): an article or another page inside a site
     * is [AddFailure.NOT_A_FEED] even when it announces its site's feed, since it's the page itself
     * that was pasted.
     */
    internal suspend fun addShowPage(address: String): AddResult = addAt(address, credentials = null, anyPage = false)

    /**
     * Follows [feed], picked from the ones a page offered. [credentials] were typed for [givenFor] (the
     * host that asked, or the page's address) and go no further than that host (research R5).
     */
    @Throws(Exception::class)
    suspend fun follow(
        feed: FoundFeed,
        credentials: Credentials?,
        givenFor: String,
    ): AddResult {
        val given = givenFor.trim().let { if ("://" in it) it else "https://$it" }
        return add(feed.url, sameHost(credentials, given, feed.url))
    }

    private suspend fun addAt(
        address: String,
        credentials: Credentials?,
        anyPage: Boolean,
    ): AddResult {
        if (!platform.supportsShows) return AddResult.Failed(AddFailure.NOT_A_FEED)
        val parsed =
            when (val result = ShowAddress.parse(address)) {
                ShowAddress.Parsed.NotWebAddress -> return AddResult.Failed(AddFailure.NOT_WEB_ADDRESS)
                ShowAddress.Parsed.Insecure -> return AddResult.Failed(AddFailure.INSECURE)
                is ShowAddress.Parsed.Ok -> result
            }
        appleShow(parsed.url)?.let { return it }
        return addFeed(parsed.url, credentials ?: parsed.credentials, followPage = true, anyPage = anyPage)
    }

    /**
     * An Apple Podcasts show link: its page announces no feed, so Apple's public lookup names it
     * (research R6, contracts/feed-fetch.md F3), as when the link is shared. Only the show's id goes
     * out. Null when [url] isn't an Apple show link.
     */
    private suspend fun appleShow(url: String): AddResult? {
        val key = SourceRecognizer.recognize(LinkNormalizer.normalize(url), supportsShows = true).identityKey
        val appleId = SourceRecognizer.appleShowId(key) ?: return null
        // Shared earlier and still waiting for its lookup: that show.
        withContext(
            dispatcher,
        ) {
            connection()
                ?.database
                ?.contentItemQueries
                ?.liveIdByIdentity(key)
                ?.executeAsOneOrNull()
        }?.let { return AddResult.AlreadyThere(it) }
        return AppleLookup.url(AppleLookup.pending(appleId))?.let { appleFeed(it) }
    }

    /** Asks Apple's lookup at [lookup] for the feed, then adds it. */
    private suspend fun appleFeed(lookup: String): AddResult {
        val body =
            when (val fetched = fetch(lookup, credentials = null, purpose = FetchPurpose.APPLE_LOOKUP)) {
                is Fetched.Answer -> fetched.body
                // Apple's lookup never takes a sign-in: a 401 there is the service's problem.
                is Fetched.Refused ->
                    return fetched.result.takeUnless { it is AddResult.NeedsSignIn }
                        ?: AddResult.Failed(AddFailure.SERVER_ERROR)
            }
        val feedUrl = withContext(Dispatchers.Default) { AppleLookup.feedUrl(body.bytes) }
        return feedUrl?.let { addFeed(it, credentials = null, followPage = false) }
            ?: AddResult.Failed(AddFailure.NOT_A_FEED)
    }

    private suspend fun addFeed(
        url: String,
        credentials: Credentials?,
        followPage: Boolean,
        anyPage: Boolean = true,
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
                if (anyPage || isShowPage(url, body)) {
                    fromPage(read.feeds, body, url, credentials, followPage)
                } else {
                    AddResult.Failed(AddFailure.NOT_A_FEED)
                }
            FeedParser.Result.TooLarge -> AddResult.Failed(AddFailure.TOO_LARGE)
            FeedParser.Result.NotAFeed -> AddResult.Failed(AddFailure.NOT_A_FEED)
        }
    }

    /** Whether the page read stands for a show: not one inside a site, nor one that says it's an article. */
    private suspend fun isShowPage(
        pasted: String,
        body: FeedResponse.Body,
    ): Boolean {
        val url = LinkNormalizer.normalize(body.finalUrl)
        // Both: a removed article often redirects to its site's home page, which isn't what was pasted.
        if (!LinkScope.mayBeShowPage(LinkNormalizer.normalize(pasted)) || !LinkScope.mayBeShowPage(url)) return false
        // With a query it may be an article (`/?p=123`).
        val isHome = LinkNormalizer.parse(url)?.let { it.path.isEmpty() && it.query.isEmpty() } == true
        return isHome ||
            withContext(Dispatchers.Default) {
                val metas = Html.metas(Html.decode(body.bytes, body.contentType))
                Html.meta(metas, "og:type")?.trim()?.equals("article", ignoreCase = true) != true
            }
    }

    /** A page instead of a feed: its announced feeds, or failing those the ones it links or names. */
    private suspend fun fromPage(
        announced: List<FoundFeed>,
        body: FeedResponse.Body,
        url: String,
        credentials: Credentials?,
        followPage: Boolean,
    ): AddResult {
        // None announced: the feeds the page links in its text or names in its data.
        val linked =
            if (announced.isEmpty() && followPage) {
                withContext(Dispatchers.Default) {
                    val scanned = body.bytes.copyOf(minOf(body.bytes.size, FeedDiscovery.PAGE_MAX))
                    FeedDiscovery.linked(FeedText.decode(scanned), body.finalUrl)
                }
            } else {
                null
            }
        val feeds = announced.ifEmpty { linked?.feeds.orEmpty() }
        return when {
            feeds.isEmpty() -> AddResult.Failed(AddFailure.NOT_A_FEED)
            // One announced feed is followed straight away (research R6); a linked one only
            // when it's clearly the page's own.
            feeds.size == 1 && followPage && linked?.followOne != false -> {
                val feedUrl = feeds.single().url
                addFeed(feedUrl, sameHost(credentials, url, feedUrl), followPage = false)
            }
            else -> AddResult.ChooseFeed(feeds)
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
        purpose: FetchPurpose = FetchPurpose.FEED,
    ): Fetched {
        val body =
            when (val response = checks.probe(url, purpose = purpose)) {
                FeedResponse.Offline -> return Fetched.Refused(AddResult.Failed(AddFailure.OFFLINE))
                is FeedResponse.Failure ->
                    return Fetched.Refused(AddResult.Failed(failureOf(FeedAnswers.outcomeOf(response))))
                is FeedResponse.Body -> response
            }
        return when (val outcome = FeedAnswers.outcomeOf(body)) {
            CheckOutcome.OK -> Fetched.Answer(body)
            CheckOutcome.SIGN_IN_FAILED ->
                when {
                    credentials != null -> signedIn(url, body, credentials)
                    // No way to sign in was offered, so no password could work: not worth asking for one.
                    body.wwwAuthenticate.isEmpty() -> Fetched.Refused(AddResult.Failed(AddFailure.SERVER_ERROR))
                    else ->
                        Fetched.Refused(
                            AddResult.NeedsSignIn(FeedUrls.origin(body.finalUrl).orEmpty(), body.finalUrl),
                        )
                }
            else -> Fetched.Refused(AddResult.Failed(failureOf(outcome)))
        }
    }

    /**
     * The one retry after [challenged]'s challenge, with [credentials] for [url]'s host only
     * (research R5, F8). A second refusal, or a challenge MeTime can't answer, is a failed sign-in.
     */
    private suspend fun signedIn(
        url: String,
        challenged: FeedResponse.Body,
        credentials: Credentials,
    ): Fetched {
        val host = FeedUrls.origin(url)
        val header =
            host?.let {
                AuthChallenge.answer(
                    challenged.wwwAuthenticate,
                    credentials,
                    challenged.finalUrl,
                    it,
                )
            }
        if (host == null || header == null) return Fetched.Refused(AddResult.Failed(AddFailure.SIGN_IN_FAILED))
        val response = checks.probe(challenged.finalUrl, header, host, attempt = 1)
        val outcome = FeedAnswers.outcomeOf(response)
        return when {
            response is FeedResponse.Body && outcome == CheckOutcome.OK -> Fetched.Answer(response)
            response is FeedResponse.Offline -> Fetched.Refused(AddResult.Failed(AddFailure.OFFLINE))
            else -> Fetched.Refused(AddResult.Failed(failureOf(outcome)))
        }
    }

    /**
     * Signs in to a show that needs it, or changes its sign-in (scenarios 2.3–2.5): checked with
     * the feed at once; kept only when the feed accepts it, and then the show is checked.
     */
    @Throws(Exception::class)
    suspend fun signIn(
        itemId: String,
        credentials: Credentials,
    ): SignInResult {
        val info =
            withContext(dispatcher) { repository()?.fetchInfo(itemId) } ?: return SignInResult.Failed(AddFailure.GONE)
        val host = FeedUrls.origin(info.feedUrl) ?: return SignInResult.Failed(AddFailure.GONE)
        when (val fetched = fetch(info.feedUrl, credentials)) {
            is Fetched.Refused -> {
                val failure = (fetched.result as? AddResult.Failed)?.reason ?: AddFailure.SIGN_IN_FAILED
                return if (failure == AddFailure.SIGN_IN_FAILED) SignInResult.Rejected else SignInResult.Failed(failure)
            }
            is Fetched.Answer -> Unit
        }
        try {
            platform.credentials.put(itemId, host, credentials)
        } catch (e: CredentialStoreUnavailable) {
            coreLog.w { "Credentials not kept: ${e::class.simpleName}" }
            return SignInResult.Failed(AddFailure.STORAGE)
        }
        val saved =
            change { connection ->
                ShowsRepository(connection).setSignIn(itemId, needsSignIn = false, hasCredentials = true, now = now())
                ChangeResult.Changed
            }
        if (saved != ChangeResult.Changed) return SignInResult.Failed(AddFailure.STORAGE)
        checks.refresh(itemId)
        return SignInResult.Ok
    }

    /** "Remove sign-in" in the show's settings: the credentials are forgotten at once. */
    @Throws(Exception::class)
    suspend fun removeSignIn(itemId: String): ChangeResult {
        try {
            platform.credentials.remove(itemId)
        } catch (e: CredentialStoreUnavailable) {
            coreLog.w { "Credentials not removed: ${e::class.simpleName}" }
            return ChangeResult.Failed(CaptureFailure.STORAGE_ERROR)
        }
        return change { connection ->
            if (connection.database.feedShowQueries
                    .selectById(itemId)
                    .executeAsOneOrNull() == null
            ) {
                ChangeResult.NotFound
            } else {
                ShowsRepository(connection).setSignIn(itemId, needsSignIn = false, hasCredentials = false, now = now())
                ChangeResult.Changed
            }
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
                    // A live session would write its own place over this (US1 review): it ends first.
                    closeLiveSession(episodeId)
                    val at = now()
                    val state = if (finished) ItemState.Finished else ItemState.Unplayed
                    db.feedEpisodeQueries.setPlayback(state.raw, 0, at, episodeId)
                    if (finished) connection.episodeEvent(episode.show_id, episodeId, EventType.Finished, at)
                    ShowsRepository(connection).recount(episode.show_id)
                    ChangeResult.Changed
                }
            }
        }

    /** A post's or episode's text for the reader (research R10), or null without any. */
    @Throws(Exception::class)
    suspend fun page(episodeId: String): EpisodePage? =
        withContext(dispatcher) {
            val episode =
                connection()
                    ?.database
                    ?.feedEpisodeQueries
                    ?.selectById(episodeId)
                    ?.executeAsOneOrNull()
            episode?.takeIf { !it.content.isNullOrBlank() }?.let(::pageOf)
        }

    /** A show's description in the reader, as its notes (T027). */
    @Throws(Exception::class)
    suspend fun showNotes(itemId: String): EpisodePage? =
        withContext(dispatcher) {
            val db = connection()?.database ?: return@withContext null
            val show = db.feedShowQueries.selectById(itemId).executeAsOneOrNull() ?: return@withContext null
            val title =
                db.contentItemQueries
                    .selectById(itemId)
                    .executeAsOneOrNull()
                    ?.title
                    .orEmpty()
            show.description?.takeIf { it.isNotBlank() }?.let {
                EpisodePage(
                    title,
                    ReaderTemplate.document(title, it),
                    isFull = true,
                    webUrl =
                        show.web_url?.let {
                            FeedUrls.https(it)
                                ?: it
                        },
                )
            }
        }

    /**
     * How a post or a file-less episode opens (FR-050): a blog's post in the reader (else its web
     * page); a podcast episode without a playable file at its web page (else its text in the reader).
     */
    @Throws(Exception::class)
    suspend fun openEpisode(episodeId: String): EpisodeOpenResult =
        withContext(dispatcher) {
            val db = connection()?.database ?: return@withContext EpisodeOpenResult.NotFound
            beforeOpen(episodeId)
            val episode =
                db.feedEpisodeQueries.selectById(episodeId).executeAsOneOrNull()
                    ?: return@withContext EpisodeOpenResult.NotFound
            val type =
                db.feedShowQueries
                    .selectById(
                        episode.show_id,
                    ).executeAsOneOrNull()
                    ?.show_type
                    ?.let(ShowType::from)
            val playable = MediaKind.from(episode.media_type).let { it == MediaKind.AUDIO || it == MediaKind.VIDEO }
            val web = episode.web_url?.let(FeedUrls::https)
            val hasText = !episode.content.isNullOrBlank()
            when {
                type != ShowType.BLOG && playable -> EpisodeOpenResult.NotOpenable
                type == ShowType.BLOG && hasText -> reader(episode)
                web != null -> EpisodeOpenResult.Browser(web)
                hasText -> reader(episode)
                else -> EpisodeOpenResult.NotOpenable
            }
        }

    private fun reader(episode: Feed_episode): EpisodeOpenResult.Reader =
        EpisodeOpenResult.Reader(
            pageOf(episode),
            ReadingSession(dispatcher, connection, isCorruption, ::now, episode.id, episode.show_id),
        )

    private fun pageOf(episode: Feed_episode): EpisodePage =
        EpisodePage(
            title = episode.title,
            html = ReaderTemplate.document(episode.title, episode.content.orEmpty()),
            isFull = episode.content_is_full == 1L,
            webUrl = episode.web_url?.let { FeedUrls.https(it) ?: it },
        )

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
            platform.credentials.put(itemId, FeedUrls.origin(feedUrl).orEmpty(), credentials)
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
    if (credentials == null || FeedUrls.origin(givenFor) == FeedUrls.origin(sentTo)) return credentials
    coreLog.i { "Credentials not kept: the feed is on another host" }
    return null
}
