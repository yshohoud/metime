package app.metime.core.shows

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.fakes.exported
import app.metime.core.fakes.feedItems
import app.metime.core.fakes.testResource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.test.assertIs

/** A core with shows on, and a fetcher that answers from a table instead of the network. */
internal class ShowsTestSupport(
    val platform: TestPlatformServices = TestPlatformServices(),
) {
    val core = AppCore(platform.services)

    /** Answers by address; an address not in the table is a 404. */
    val responses = mutableMapOf<String, (FeedFetch) -> FeedResponse>()
    val requests = mutableListOf<FeedFetch>()

    /** Each check's outcome as the fetcher completes it. */
    val completed = Channel<FeedCheckOutcome>(Channel.UNLIMITED)

    suspend fun start(): ShowsTestSupport = also { assertIs<StartupState.Ready>(core.start()) }

    /** Runs one fetch loop, as each app does, until [scope] ends. */
    fun runFetcher(scope: CoroutineScope): Job =
        scope.launch {
            core.answerFeedChecks(
                answer = { fetch ->
                    requests += fetch
                    responses[fetch.url]?.invoke(fetch) ?: body(fetch.url, ByteArray(0), status = 404)
                },
                onOutcome = { completed.send(it) },
            )
        }

    fun serve(
        url: String,
        resource: String,
        etag: String? = null,
    ) {
        responses[url] = { body(url, testResource("feeds/$resource"), etag = etag) }
    }

    /** The next check's outcome, waiting in real time (the core works on real threads). */
    suspend fun nextOutcome(): FeedCheckOutcome = real { completed.receive() }

    fun close() = core.close()

    /** The show's feed address, as the app exports it. */
    suspend fun feedUrl(showId: String): String =
        checkNotNull(core.exported().item(showId).show) { "Item $showId isn't exported as a show" }.feedUrl

    /** Whether neither the Library nor the export holds any show. */
    suspend fun noShows(): Boolean =
        core.feedItems().none { it.show != null } && core.exported().items.none { it.show != null }

    /** One episode as the show's screen lists it. */
    suspend fun episode(
        showId: String,
        episodeId: String,
    ): Episode =
        core.shows
            .episodes(showId)
            .episodes
            .first { it.id == episodeId }

    companion object {
        @Suppress("LongParameterList") // A response's fields, each with a default, named at each call.
        fun body(
            url: String,
            bytes: ByteArray,
            status: Int = 200,
            etag: String? = null,
            lastModified: String? = null,
            contentType: String? = "application/rss+xml",
            finalUrl: String = url,
            permanentRedirect: Boolean = false,
            truncated: Boolean = false,
            challenge: List<String> = emptyList(),
        ) = FeedResponse.Body(
            finalUrl = finalUrl,
            status = status,
            contentType = contentType,
            etag = etag,
            lastModified = lastModified,
            wwwAuthenticate = challenge,
            permanentRedirect = permanentRedirect,
            bytes = bytes,
            truncated = truncated,
        )
    }
}

/**
 * One fetch loop, as each app runs: answers the core's feed requests with [answer] until the core
 * closes or the caller is cancelled, and hands each check's outcome to [onOutcome]. A check's
 * follow-up (a sign-in retry) is sent at once, as the apps do.
 */
internal suspend fun AppCore.answerFeedChecks(
    answer: (FeedFetch) -> FeedResponse,
    onOutcome: suspend (FeedCheckOutcome) -> Unit = {},
) {
    while (true) {
        var fetch: FeedFetch? = feedChecks.next() ?: break
        while (fetch != null) {
            val outcome = feedChecks.complete(fetch, answer(fetch))
            onOutcome(outcome)
            fetch = outcome.next
        }
    }
}

/** Runs [block] in real time with a timeout: `runTest`'s virtual clock doesn't see the core's threads. */
internal suspend fun <T> real(
    millis: Long = 10_000,
    block: suspend () -> T,
): T = withContext(Dispatchers.Default.limitedParallelism(1)) { withTimeout(millis) { block() } }

internal suspend fun pause(millis: Long = 100) = real { delay(millis) }
