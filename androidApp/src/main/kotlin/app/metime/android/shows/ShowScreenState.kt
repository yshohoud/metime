package app.metime.android.shows

import android.content.res.Resources
import android.database.SQLException
import android.util.Log
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.metime.android.R
import app.metime.android.shell.AppSession
import app.metime.core.feed.ChangeResult
import app.metime.core.shows.CheckStatus
import app.metime.core.shows.Episode
import app.metime.core.shows.EpisodeOpenResult
import app.metime.core.shows.EpisodePage
import app.metime.core.shows.ReadingSession
import app.metime.core.shows.Show
import app.metime.core.shows.ShowType
import app.metime.core.shows.Shows
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

/** What the reader shows: a page, and the reading it records (none for notes). */
class ReaderTarget(
    val page: EpisodePage,
    val session: ReadingSession?,
)

/**
 * A show's screen's state and what it does (feature 005 T084): the show and its episodes read from
 * the library a page at a time, its check, and the episode actions. Library errors are said in a
 * snackbar, never a crash (the library may close under it in a restart or an erase).
 */
@Stable
class ShowScreenState(
    private val session: AppSession,
    val itemId: String,
    private val scope: CoroutineScope,
    private val res: Resources,
    val snackbars: SnackbarHostState,
    /** Opens a web address in the browser. */
    private val browse: (String) -> Unit,
) {
    private val core = session.core
    var show by mutableStateOf<Show?>(null)
        private set
    var episodes by mutableStateOf<List<Episode>>(emptyList())
        private set
    var nextOffset by mutableStateOf<Int?>(null)
        private set
    var loaded by mutableStateOf(false)
        private set
    var status by mutableStateOf<CheckStatus>(CheckStatus.Idle)
    var refreshing by mutableStateOf(false)
        private set
    var signingIn by mutableStateOf(false)
    var confirmsRemove by mutableStateOf(false)
    var reading by mutableStateOf<ReaderTarget?>(null)
        private set
    var now by mutableLongStateOf(core.nowMillis())
        private set
    private var opening = false

    val isBlog: Boolean get() = show?.type == ShowType.BLOG

    private fun say(text: Int) {
        scope.launch { snackbars.showSnackbar(res.getString(text)) }
    }

    /**
     * [block]'s answer, or null when the library couldn't answer: closed meanwhile (a restart or an
     * erase), damaged, or its storage failing. Logged by kind only (Constitution X, XI).
     */
    private suspend fun <T> library(
        what: String,
        block: suspend () -> T,
    ): T? =
        try {
            block()
        } catch (e: CancellationException) {
            throw e // Not a library error: the caller went.
        } catch (e: IllegalStateException) {
            failed(what, e)
        } catch (e: SQLException) {
            failed(what, e)
        } catch (e: IOException) {
            failed(what, e)
        }

    private fun failed(
        what: String,
        error: Exception,
    ): Nothing? {
        Log.w(TAG, "$what failed: ${error::class.simpleName}")
        return null
    }

    /** Bumped by every reload, so a page read before it isn't added after it (US6 review). */
    private var generation = 0

    /** Asks for a check, reads the show, then reads again at every change until the screen goes. */
    suspend fun watch(openSignIn: Boolean) {
        core.feedChecks.showOpened(itemId)
        reload()
        if (openSignIn && show?.needsSignIn == true) signingIn = true
        core.shows.changes(itemId).collect { reload() }
    }

    /** The check's status; a check may change the show itself (a sign-in failed), not only its episodes. */
    suspend fun watchStatus() {
        core.feedChecks.status(itemId).collect { next ->
            status = next
            if (next is CheckStatus.Done) reload()
        }
    }

    /** Reads the show and as many episodes as are on screen again, so the place in the list stays. */
    suspend fun reload() {
        val reloaded = ++generation
        val read =
            library("Show screen read") {
                val fresh = mutableListOf<Episode>()
                var offset: Int? = 0
                val wanted = maxOf(episodes.size, Shows.EPISODE_PAGE)
                while (offset != null && fresh.size < wanted) {
                    val page = core.shows.episodes(itemId, offset, Shows.EPISODE_PAGE)
                    fresh += page.episodes
                    offset = page.nextOffset
                }
                Triple(core.shows.show(itemId), fresh.distinctBy { it.id }, offset)
            }
        if (read == null) {
            say(R.string.show_read_failed)
        } else if (reloaded == generation) {
            show = read.first
            episodes = read.second
            nextOffset = read.third
            now = core.nowMillis()
        }
        loaded = true
    }

    /** True while a page is being read: the list's footer waits for it. */
    var loadingMore by mutableStateOf(false)
        private set

    suspend fun loadMore() {
        val from = nextOffset ?: return
        val before = generation
        nextOffset = null
        loadingMore = true
        val page = library("Show screen page") { core.shows.episodes(itemId, from, Shows.EPISODE_PAGE) }
        loadingMore = false
        when {
            page == null -> nextOffset = from
            // A reload ran meanwhile (a check added episodes): its list stands, offsets have moved.
            before != generation -> Unit
            else -> {
                // Never the same episode twice: the list's keys must be unique.
                episodes = (episodes + page.episodes).distinctBy { it.id }
                nextOffset = page.nextOffset
            }
        }
    }

    /** Pull to refresh: ends when this check does, or after 30 s (the request's own limit). */
    fun refresh() {
        refreshing = true
        scope.launch {
            val asked = core.nowMillis()
            core.feedChecks.refresh(itemId)
            withTimeoutOrNull(REFRESH_WAIT_MILLIS) {
                var started = false
                // The flow may still hold an earlier result, or miss "Checking" when a check ends at
                // once (offline): this check's result is the one done since it was asked for.
                core.feedChecks.status(itemId).first { next ->
                    if (next is CheckStatus.Checking) started = true
                    (next is CheckStatus.Done && next.at >= asked) || (started && next is CheckStatus.Idle)
                }
            }
            refreshing = false
        }
    }

    /** A podcast episode plays; a post, or an episode without a file, opens (FR-050). */
    fun play(episode: Episode) {
        if (episode.isPlayable && !isBlog) {
            session.episodes?.play(episode.id, core)
            return
        }
        // A second tap while the first opens does nothing (feature 004's "opening twice" case).
        if (opening || reading != null) return
        opening = true
        scope.launch {
            try {
                when (val result = library("Opening an episode") { core.shows.openEpisode(episode.id) }) {
                    is EpisodeOpenResult.Reader -> reading = ReaderTarget(result.page, result.session)
                    is EpisodeOpenResult.Browser -> browse(result.url)
                    EpisodeOpenResult.NotOpenable -> say(R.string.player_no_file)
                    EpisodeOpenResult.NotFound -> reload()
                    null -> say(R.string.episode_open_failed)
                }
            } finally {
                opening = false
            }
        }
    }

    /** A podcast episode's notes, in the reader without recording reading. */
    fun notes(episode: Episode) {
        scope.launch {
            // Null twice over: no page (gone meanwhile), or the library couldn't answer.
            val page = library("Reading notes") { core.shows.page(episode.id) ?: return@library null }
            if (page == null) say(R.string.episode_open_failed) else reading = ReaderTarget(page, null)
        }
    }

    /** Whether [episode] gets "Show notes": a podcast's playable episode with text. */
    fun hasNotes(episode: Episode): Boolean = episode.isPlayable && !isBlog && episode.hasContent

    /** The reader went (Done, back): its reading ends. */
    fun closeReader() {
        val target = reading ?: return
        reading = null
        val reading = target.session ?: return
        val closedAt = core.nowMillis()
        session.launch { reading.close(closedAt) }
    }

    fun setFinished(
        episode: Episode,
        finished: Boolean,
    ) {
        val player = session.episodes
        // The playing episode is finished through the player, so its session doesn't write over it.
        if (finished && player?.isLoaded(episode.id) == true) {
            player.markFinished()
            return
        }
        scope.launch {
            val result = library("Marking an episode") { core.shows.setEpisodeFinished(episode.id, finished) }
            if (result == null || result is ChangeResult.Failed) say(R.string.episode_change_failed)
        }
    }

    fun removeSignIn() {
        confirmsRemove = false
        scope.launch {
            val result = library("Removing a sign-in") { core.shows.removeSignIn(itemId) }
            if (result == null || result is ChangeResult.Failed) say(R.string.sign_in_remove_failed)
            reload()
        }
    }

    private companion object {
        const val REFRESH_WAIT_MILLIS = 30_000L
        const val TAG = "MeTime"
    }
}
