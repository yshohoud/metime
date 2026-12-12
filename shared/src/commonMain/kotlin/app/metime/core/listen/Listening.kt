package app.metime.core.listen

import app.metime.core.feed.storageWrite
import app.metime.core.library.LibraryConnection
import app.metime.core.library.model.ItemState
import app.metime.core.logging.coreLog
import app.metime.core.platform.CredentialStoreUnavailable
import app.metime.core.platform.PlatformServices
import app.metime.core.shows.MediaKind
import app.metime.core.shows.NotPlayableReason
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * Playing episodes in MeTime's own player (contracts/shows-api.md `Listening`, research R8). At
 * most one [ListeningSession] is live: playing another closes the first, its place saved (FR-044).
 * State lives on the library thread; sessions queue their facts there in order.
 */
class Listening internal constructor(
    private val platform: PlatformServices,
    internal val dispatcher: CoroutineDispatcher,
    private val connection: () -> LibraryConnection?,
    /** "Play next automatically" (settings): read when an episode ends. */
    private val autoPlayNext: () -> Boolean = { true },
) {
    /**
     * Facts run here. A fact that fails with something other than a storage error (handled in each
     * write) is logged by type and ends that fact, never the app (US1 review).
     */
    internal val scope =
        CoroutineScope(
            SupervisorJob() + dispatcher +
                CoroutineExceptionHandler { _, e -> coreLog.e { "A listening fact failed: ${e::class.simpleName}" } },
        )
    private var current: ListeningSession? = null
    private val playing = MutableStateFlow<NowPlaying?>(null)

    /** The episode playing, or null. */
    val nowPlaying: StateFlow<NowPlaying?> = playing.asStateFlow()

    internal val isCorruption: (Throwable) -> Boolean = platform.databaseDrivers::isCorruption

    internal fun now(): Long = platform.clock.now().toEpochMilliseconds()

    internal fun library(): LibraryConnection? = connection()

    /**
     * Called on the library thread before an episode starts: a live playlist stops unless the episode
     * is its own (feature 006).
     */
    internal var beforePlay: ((episodeId: String) -> Unit)? = null

    /** Starts or resumes an episode; closes any other session first (FR-044). */
    @Throws(Exception::class)
    suspend fun play(episodeId: String): PlayPlan =
        withContext(dispatcher) {
            beforePlay?.invoke(episodeId)
            current?.close(now())
            current = null
            val db = connection()?.database ?: return@withContext PlayPlan.NotPlayable(NotPlayableReason.STORAGE, null)
            val episode =
                db.feedEpisodeQueries.selectById(episodeId).executeAsOneOrNull()
                    ?: return@withContext PlayPlan.NotPlayable(NotPlayableReason.NOT_FOUND, null)
            val mediaUrl =
                episode.media_url ?: return@withContext PlayPlan.NotPlayable(NotPlayableReason.NO_FILE, episode.web_url)
            val kind =
                MediaKind.from(episode.media_type)?.takeIf { it == MediaKind.AUDIO || it == MediaKind.VIDEO }
                    ?: return@withContext PlayPlan.NotPlayable(NotPlayableReason.UNSUPPORTED, episode.web_url)
            val showItem = db.contentItemQueries.selectById(episode.show_id).executeAsOneOrNull()
            val show = db.feedShowQueries.selectById(episode.show_id).executeAsOneOrNull()
            val nowPlaying =
                NowPlaying(
                    episodeId = episode.id,
                    showId = episode.show_id,
                    title = episode.title,
                    showTitle = showItem?.title.orEmpty(),
                    artworkUrl = episode.artwork_url ?: showItem?.thumbnail_url,
                    kind = kind,
                )
            val state = ItemState.from(episode.state)
            val session =
                ListeningSession(
                    listening = this@Listening,
                    episodeId = episode.id,
                    showId = episode.show_id,
                    state = state,
                    durationSeconds = episode.duration_seconds,
                    nowPlaying = nowPlaying,
                )
            current = session
            PlayPlan.Stream(
                session = session,
                mediaUrl = mediaUrl,
                kind = kind,
                startAtSeconds = ListeningRules.startAt(episode.progress_seconds, state == ItemState.Finished),
                signInHost = if (show?.has_credentials == 1L) signInHost(episode.show_id) else null,
                showId = episode.show_id,
                title = nowPlaying.title,
                showTitle = nowPlaying.showTitle,
                artworkUrl = nowPlaying.artworkUrl,
            )
        }

    /**
     * What follows [episodeId] when it ends on its own, outside a playlist: its show's next newer
     * episode not finished yet that MeTime can play, while "Play next automatically" is on and the
     * show is still in the Library; else null. A damaged or busy library means nothing follows.
     */
    @Throws(Exception::class)
    suspend fun nextAfter(episodeId: String): NextEpisode? =
        withContext(dispatcher) {
            if (!autoPlayNext()) return@withContext null
            val db = connection()?.database ?: return@withContext null
            storageWrite(isCorruption, { null }) {
                val queries = db.feedEpisodeQueries
                val showId = queries.selectById(episodeId).executeAsOneOrNull()?.show_id ?: return@storageWrite null
                val show = db.contentItemQueries.selectById(showId).executeAsOneOrNull()
                if (show == null || show.deleted_at != null) return@storageWrite null
                val rows = queries.playOrder(showId).executeAsList()
                val order =
                    rows.map {
                        ListeningRules.Queued(
                            it.id,
                            finished = ItemState.from(it.state) == ItemState.Finished,
                            playable = it.media_url != null && MediaKind.from(it.media_type).isPlayable(),
                        )
                    }
                val next = ListeningRules.nextNewer(order, episodeId) ?: return@storageWrite null
                val kind = MediaKind.from(rows.first { it.id == next }.media_type) ?: return@storageWrite null
                NextEpisode(next, kind)
            }
        }

    private fun MediaKind?.isPlayable() = this == MediaKind.AUDIO || this == MediaKind.VIDEO

    private fun signInHost(showId: String): String? =
        try {
            platform.credentials.get(showId)?.host
        } catch (e: CredentialStoreUnavailable) {
            coreLog.w { "Credentials unavailable for playback: ${e::class.simpleName}" }
            null
        }

    /** Called on the library thread. */
    internal fun started(session: ListeningSession) {
        if (session === current) playing.value = session.nowPlaying
    }

    /** Called on the library thread: [session] ended, was stopped or finished. */
    internal fun ended(session: ListeningSession) {
        if (session === current) {
            current = null
            playing.value = null
        }
    }

    /** Called on the library thread: the episode was marked from its list; its session saves and ends. */
    internal fun closeIfLive(episodeId: String) {
        current?.takeIf { it.episodeId == episodeId }?.close(now())
    }

    /** The core is closing or erasing: drop the session without writing. */
    internal fun abandon() {
        current?.abandon()
        current = null
        playing.value = null
    }
}
