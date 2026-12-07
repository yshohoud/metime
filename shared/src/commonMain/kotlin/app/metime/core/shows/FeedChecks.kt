package app.metime.core.shows

import app.metime.core.library.LibraryConnection
import app.metime.core.logging.coreLog
import app.metime.core.platform.CredentialStoreUnavailable
import app.metime.core.platform.PlatformServices
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Plans feed requests and applies their answers (contracts/shows-api.md `FeedChecks`,
 * contracts/feed-fetch.md F1, research R11). The apps run up to [IN_FLIGHT_MAX] loops of
 * [next] → fetch → [complete] while MeTime is open; the core never fetches by itself.
 */
@Suppress("TooManyFunctions") // The contract's triggers, the fetch loop and the add probe share one queue and lock.
class FeedChecks internal constructor(
    private val platform: PlatformServices,
    private val dispatcher: CoroutineDispatcher,
    private val connection: () -> LibraryConnection?,
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val lock = Mutex()

    /** Shows (by item id) and one-off add requests (by token) waiting for a fetch, in order. */
    private val queue = LinkedHashMap<String, Queued>()
    private val inFlight = HashMap<String, Long>()
    private val probes = HashMap<String, Queued.Probe>()

    /** Every map here is touched only while holding [lock]. */
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val statuses = HashMap<String, MutableStateFlow<CheckStatus>>()
    private var lastCheckId = 0L

    private sealed interface Queued {
        /** A stored show's check. */
        data object Show : Queued

        /** Adding: fetch [url] and hand the answer to [answer]; nothing is stored here. */
        class Probe(
            val url: String,
            val authorization: String?,
            val authorizationHost: String?,
            val attempt: Int,
            val answer: CompletableDeferred<FeedResponse>,
            /** A feed, or Apple's lookup with its own limits (contracts/feed-fetch.md F3). */
            val purpose: FetchPurpose = FetchPurpose.FEED,
        ) : Queued
    }

    private fun repository(): ShowsRepository? = connection()?.let(::ShowsRepository)

    private fun now(): Long = platform.clock.now().toEpochMilliseconds()

    // ---- Triggers (research R11). Each returns at once. ----

    /** The show's screen opened: check it now (once per opening). */
    fun showOpened(itemId: String) = enqueue(itemId)

    /** Pull to refresh. */
    fun refresh(itemId: String) = enqueue(itemId)

    /** Shows on or near the screen in the Library: those not checked for [STALE_MILLIS] are checked. */
    fun libraryShowing(visibleItemIds: Set<String>) {
        if (!platform.supportsShows || visibleItemIds.isEmpty()) return
        scope.launch {
            val due = repository()?.dueAmong(visibleItemIds, now() - STALE_MILLIS).orEmpty()
            due.forEach(::enqueue)
        }
    }

    private fun enqueue(itemId: String) {
        if (!platform.supportsShows) return
        scope.launch {
            lock.withLock {
                if (itemId in queue || itemId in inFlight) return@withLock
                queue[itemId] = Queued.Show
                statusOf(itemId).value = CheckStatus.Checking
            }
            wake.trySend(Unit)
        }
    }

    // ---- The fetch loop ----

    /** The next request to make, waiting until there is one (the app's loops call it while MeTime is open). */
    @Throws(Exception::class)
    suspend fun next(): FeedFetch? {
        while (true) {
            val picked = lock.withLock { pick() }
            if (picked != null) {
                wake.trySend(Unit) // Another loop may take the next one.
                return picked
            }
            wake.receive()
        }
    }

    /** Called under [lock]. */
    private suspend fun pick(): FeedFetch? {
        if (inFlight.size >= IN_FLIGHT_MAX) return null
        // Requests for a show already in flight wait their turn (one fetch per show at a time).
        val ready = queue.entries.filter { it.key !in inFlight }.map { it.key to it.value }
        for ((key, queued) in ready) {
            queue.remove(key)
            val checkId = ++lastCheckId
            val fetch =
                when (queued) {
                    is Queued.Probe -> probeFetch(key, queued, checkId)
                    Queued.Show -> showFetch(key, checkId)
                }
            if (fetch != null) {
                inFlight[key] = checkId
                return fetch
            }
        }
        return null
    }

    /** Called under [lock]. */
    private fun probeFetch(
        key: String,
        probe: Queued.Probe,
        checkId: Long,
    ): FeedFetch {
        probes[key] = probe
        return FeedFetch(
            showId = key,
            url = probe.url,
            purpose = probe.purpose,
            maxBytes = if (probe.purpose == FetchPurpose.APPLE_LOOKUP) AppleLookup.MAX_BYTES else FeedParser.MAX_BYTES,
            accept = if (probe.purpose == FetchPurpose.APPLE_LOOKUP) AppleLookup.ACCEPT else ACCEPT_FEED,
            authorization = probe.authorization,
            authorizationHost = probe.authorizationHost,
            attempt = probe.attempt,
            checkId = checkId,
        )
    }

    /** The request for a stored show, or null when it's gone or waiting for a sign-in. */
    @Suppress("ReturnCount") // One early return per reason a show isn't fetched, each with its status.
    private suspend fun showFetch(
        itemId: String,
        checkId: Long,
    ): FeedFetch? {
        val info = withContext(dispatcher) { repository()?.fetchInfo(itemId) }
        if (info == null) {
            statusOf(itemId).value = CheckStatus.Idle
            return null
        }
        if (info.needsSignIn) {
            // Nothing is sent until the user signs in (research R7, FR-022).
            statusOf(itemId).value = CheckStatus.Done(CheckOutcome.SIGN_IN_FAILED, now())
            return null
        }
        // An Apple Podcasts show link asks Apple for its feed first (research R6, F3).
        info.pendingLookup?.let { pending ->
            // A lookup this version doesn't know (a newer one's) waits: the link isn't a feed (invariant 5).
            val lookup =
                AppleLookup.url(pending) ?: run {
                    statusOf(itemId).value = CheckStatus.Idle
                    return null
                }
            return FeedFetch(
                itemId,
                lookup,
                FetchPurpose.APPLE_LOOKUP,
                AppleLookup.MAX_BYTES,
                AppleLookup.ACCEPT,
                checkId = checkId,
            )
        }
        return feedFetch(itemId, info.feedUrl, checkId).copy(
            ifNoneMatch = info.etag.takeIf { info.firstFilled },
            ifModifiedSince = info.lastModified.takeIf { info.firstFilled },
        )
    }

    private fun feedFetch(
        itemId: String,
        url: String,
        checkId: Long,
    ) = FeedFetch(
        showId = itemId,
        url = url,
        purpose = FetchPurpose.FEED,
        maxBytes = FeedParser.MAX_BYTES,
        accept = ACCEPT_FEED,
        checkId = checkId,
    )

    /**
     * Apple's answer: the show takes the feed it names and the same check reads it next; no feed
     * named is "not a feed" and the link waits for the next check (research R6).
     */
    private suspend fun applyLookup(
        fetch: FeedFetch,
        response: FeedResponse,
    ): FeedCheckOutcome {
        val outcome = FeedAnswers.outcomeOf(response)
        if (response !is FeedResponse.Body || outcome != CheckOutcome.OK) {
            // Apple's lookup never takes a sign-in: a 401 there is the service's problem, not the show's.
            val failure = if (outcome == CheckOutcome.SIGN_IN_FAILED) CheckOutcome.SERVER_ERROR else outcome
            return if (response is FeedResponse.Offline) FeedCheckOutcome(failure) else recorded(fetch.showId, failure)
        }
        val feedUrl =
            withContext(Dispatchers.Default) { AppleLookup.feedUrl(response.bytes) }
                ?: return recorded(fetch.showId, CheckOutcome.NOT_A_FEED)
        val resolution =
            withContext(dispatcher) { repository()?.resolveLookup(fetch.showId, feedUrl, now()) }
        return when (resolution) {
            null -> FeedCheckOutcome(CheckOutcome.GONE)
            ShowsRepository.LookupResolution.NoFeed -> recorded(fetch.showId, CheckOutcome.NOT_A_FEED)
            // Already followed: this repeat is gone and that show moved up; nothing more to read.
            is ShowsRepository.LookupResolution.AlreadyThere -> FeedCheckOutcome(CheckOutcome.OK)
            ShowsRepository.LookupResolution.Resolved ->
                FeedCheckOutcome(CheckOutcome.OK, next = feedFetch(fetch.showId, feedUrl, fetch.checkId))
        }
    }

    /** Applies the fetcher's answer: parses and merges in one transaction (research R7). */
    @Throws(Exception::class)
    suspend fun complete(
        fetch: FeedFetch,
        response: FeedResponse,
    ): FeedCheckOutcome {
        // Not cancellable: a loop stopped mid-call must not leave the show in flight for good (stage 1 review).
        val probe =
            withContext(NonCancellable) {
                lock.withLock {
                    if (inFlight[fetch.showId] != fetch.checkId) return@withContext STALE
                    inFlight.remove(fetch.showId)
                    probes.remove(fetch.showId) ?: NOT_A_PROBE
                }
            }
        if (probe === STALE) return FeedCheckOutcome(CheckOutcome.NOT_MODIFIED)
        wake.trySend(Unit)
        if (probe is Queued.Probe) {
            probe.answer.complete(response)
            return FeedCheckOutcome(FeedAnswers.outcomeOf(response))
        }
        var outcome: FeedCheckOutcome? = null
        try {
            outcome =
                try {
                    applyToShow(fetch, response)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IllegalStateException) {
                    // A library closed mid-check: nothing was half-written (one transaction).
                    coreLog.w { "Feed check not applied: ${e::class.simpleName}" }
                    FeedCheckOutcome(CheckOutcome.NETWORK)
                }
        } finally {
            // Any other failure (or cancellation) propagates; the show doesn't stay "Checking" (stage 1 review).
            val status = outcome?.let { CheckStatus.Done(it.outcome, now()) } ?: CheckStatus.Idle
            withContext(NonCancellable) {
                lock.withLock {
                    // A sign-in retry continues this check: still in flight, still "Checking", unless
                    // another check of the show started meanwhile (then the retry isn't sent).
                    val retry = outcome?.next
                    if (retry != null && fetch.showId !in inFlight) {
                        inFlight[fetch.showId] = fetch.checkId
                    } else {
                        if (retry != null) outcome = outcome?.copy(next = null)
                        statusOf(fetch.showId).value = status
                    }
                }
            }
        }
        val result = requireNotNull(outcome) // Set, or the try above threw.
        coreLog.i { "feed check: ${result.outcome.raw}, ${result.added} added" }
        return result
    }

    private suspend fun applyToShow(
        fetch: FeedFetch,
        response: FeedResponse,
    ): FeedCheckOutcome {
        if (fetch.purpose == FetchPurpose.APPLE_LOOKUP) return applyLookup(fetch, response)
        val outcome = FeedAnswers.outcomeOf(response)
        if (outcome == CheckOutcome.SIGN_IN_FAILED && response is FeedResponse.Body) {
            signInRetry(fetch, response)?.let { return FeedCheckOutcome(outcome, next = it) }
        }
        if (response !is FeedResponse.Body || outcome != CheckOutcome.OK) {
            return recordFailure(fetch.showId, response, outcome)
        }
        val parsed =
            withContext(
                Dispatchers.Default,
            ) { FeedParser.read(response.bytes, response.finalUrl, response.contentType) }
        return when (parsed) {
            is FeedParser.Result.Feed -> withContext(dispatcher) { applyFeed(fetch.showId, response, parsed.feed) }
            FeedParser.Result.TooLarge -> recorded(fetch.showId, CheckOutcome.TOO_LARGE)
            else -> recorded(fetch.showId, CheckOutcome.NOT_A_FEED)
        }
    }

    /** A check that read nothing: recorded (offline isn't a check, research R11); a 401 asks for a sign-in. */
    private suspend fun recordFailure(
        itemId: String,
        response: FeedResponse,
        outcome: CheckOutcome,
    ): FeedCheckOutcome {
        if (response is FeedResponse.Offline) return FeedCheckOutcome(outcome)
        withContext(dispatcher) {
            val repository = repository() ?: return@withContext
            val info = repository.fetchInfo(itemId) ?: return@withContext
            if (outcome == CheckOutcome.SIGN_IN_FAILED) {
                repository.setSignIn(itemId, needsSignIn = true, hasCredentials = info.hasCredentials, now = now())
            }
            repository.recordCheck(itemId, outcome, now())
        }
        return FeedCheckOutcome(outcome)
    }

    /** Called on the library thread: the merge and the fetch metadata, in one transaction (research R7). */
    private fun applyFeed(
        itemId: String,
        body: FeedResponse.Body,
        feed: ParsedFeed,
    ): FeedCheckOutcome {
        val repository = repository() ?: return FeedCheckOutcome(CheckOutcome.NETWORK)
        val info = repository.fetchInfo(itemId) ?: return FeedCheckOutcome(CheckOutcome.GONE)
        // A shared show's first read takes the address it ended at, whatever the redirect: a show
        // is its feed after redirects (FR-014, US5 review).
        val moved =
            FeedAnswers.movedTo(info.feedUrl, body, feed)
                ?: FeedUrls.https(body.finalUrl)?.takeIf { !info.firstFilled && it != info.feedUrl }
        if (moved != null && !info.firstFilled) {
            // Already followed at that address: this share is a repeat of it.
            repository.liveShowFor(moved)?.takeIf { it != itemId }?.let { other ->
                repository.mergeRepeat(itemId, other, now())
                return FeedCheckOutcome(CheckOutcome.OK)
            }
        }
        // A move another show blocks doesn't happen; then nothing about it applies (stage 1 review).
        val movedTo = moved?.takeIf { repository.canMoveTo(itemId, it) }
        if (movedTo != null && info.hasCredentials && FeedUrls.origin(movedTo) != FeedUrls.origin(info.feedUrl)) {
            // Credentials never follow a feed to another host, or another port of it (research R7, US4 review).
            forgetCredentials(itemId)
            repository.setSignIn(itemId, needsSignIn = true, hasCredentials = false, now = now())
        }
        val meta = ShowsRepository.FetchMeta(body.etag, body.lastModified, movedTo)
        val added = repository.applyFeed(itemId, feed, meta, now()) ?: return FeedCheckOutcome(CheckOutcome.GONE)
        return FeedCheckOutcome(CheckOutcome.OK, added)
    }

    /**
     * The check's one retry with the show's credentials, answering the challenge (research R5, F8),
     * or null: already retried, no credentials, the store locked, or a challenge or host that
     * can't be answered. Then the 401 stands and the show asks for a sign-in.
     */
    private suspend fun signInRetry(
        fetch: FeedFetch,
        response: FeedResponse.Body,
    ): FeedFetch? {
        if (fetch.attempt != 0 || response.wwwAuthenticate.isEmpty()) return null
        val info = withContext(dispatcher) { repository()?.fetchInfo(fetch.showId) } ?: return null
        if (!info.hasCredentials) return null
        val stored =
            try {
                platform.credentials.get(fetch.showId)
            } catch (e: CredentialStoreUnavailable) {
                coreLog.w { "Credentials unavailable: ${e::class.simpleName}" }
                null
            } ?: return null
        val header =
            AuthChallenge.answer(response.wwwAuthenticate, stored.credentials, response.finalUrl, stored.host)
                ?: return null
        return fetch.copy(url = response.finalUrl, authorization = header, authorizationHost = stored.host, attempt = 1)
    }

    private suspend fun recorded(
        itemId: String,
        outcome: CheckOutcome,
    ): FeedCheckOutcome {
        withContext(dispatcher) { repository()?.recordCheck(itemId, outcome, now()) }
        return FeedCheckOutcome(outcome)
    }

    private fun forgetCredentials(itemId: String) {
        try {
            platform.credentials.remove(itemId)
        } catch (e: CredentialStoreUnavailable) {
            coreLog.w { "Credentials not removed: ${e::class.simpleName}" }
        }
    }

    /** Progress for the show's screen. */
    fun status(itemId: String): Flow<CheckStatus> = flow { emitAll(lock.withLock { statusOf(itemId) }.asStateFlow()) }

    /** Called under [lock]. */
    private fun statusOf(itemId: String): MutableStateFlow<CheckStatus> =
        statuses.getOrPut(itemId) { MutableStateFlow(CheckStatus.Idle) }

    // ---- Adding (Shows.add) ----

    /** Fetches [url] for an add through the apps' loops and waits for the answer. */
    internal suspend fun probe(
        url: String,
        authorization: String? = null,
        authorizationHost: String? = null,
        attempt: Int = 0,
        purpose: FetchPurpose = FetchPurpose.FEED,
    ): FeedResponse {
        val answer = CompletableDeferred<FeedResponse>()
        val key =
            lock.withLock {
                if (connection() == null) return FeedResponse.Offline
                "add:${++lastCheckId}".also {
                    queue[it] = Queued.Probe(url, authorization, authorizationHost, attempt, answer, purpose)
                }
            }
        wake.trySend(Unit)
        try {
            return answer.await()
        } finally {
            // An add given up (the sheet closed) isn't fetched for nobody later (T076 review).
            if (!answer.isCompleted) withContext(NonCancellable) { lock.withLock { queue.remove(key) } }
        }
    }

    /**
     * Drops everything queued or in flight when the library closes (shutdown, erase): adds waiting
     * for an answer get Offline, and late answers to dropped requests change nothing. The app's
     * loops keep waiting in [next] for the library to open again.
     */
    internal suspend fun reset() {
        lock.withLock {
            queue.values.filterIsInstance<Queued.Probe>().forEach { it.answer.complete(FeedResponse.Offline) }
            probes.values.forEach { it.answer.complete(FeedResponse.Offline) }
            queue.clear()
            inFlight.clear()
            probes.clear()
            statuses.values.forEach { it.value = CheckStatus.Idle }
        }
    }

    companion object {
        /** Markers for [complete]: an answer nobody waits for any more, and one for a stored show. */
        private val STALE = Any()
        private val NOT_A_PROBE = Any()

        /** At most this many feed requests at once (research R11). */
        const val IN_FLIGHT_MAX = 4

        /** A show on screen is checked when its last check is older than this (research R11). */
        const val STALE_MILLIS = 4L * 60 * 60 * 1_000

        /** contracts/feed-fetch.md "How" (F1, F2). */
        const val ACCEPT_FEED =
            "application/rss+xml, application/atom+xml, application/xml;q=0.9, text/xml;q=0.9, text/html;q=0.5"
    }
}
