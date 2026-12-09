package app.metime.core.open

import app.metime.core.capture.LinkNormalizer
import app.metime.core.feed.storageWrite
import app.metime.core.library.LibraryConnection
import app.metime.core.library.model.Availability
import app.metime.core.library.model.ContentItem
import app.metime.core.library.model.EngagementEvent
import app.metime.core.library.model.EventType
import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.Validation
import app.metime.core.library.model.toDomain
import app.metime.core.library.model.toRow
import app.metime.core.logging.coreLog
import app.metime.core.open.sources.SourceProfiles
import app.metime.core.platform.Clock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile

/**
 * Opens library items (contracts/open-api.md, research R1, R6, R8): picks the viewer from the
 * item's source profile, records "opened", and keeps one [ViewingSession] per item while its
 * viewer is open. All state changes run on the library dispatcher, which runs one task at a time,
 * so sessions have a single owner (Constitution VIII).
 */
class ItemOpener internal constructor(
    internal val connection: LibraryConnection,
    internal val dispatcher: CoroutineDispatcher,
    private val clock: Clock,
    internal val context: OpenContext,
    internal val isCorruption: (Throwable) -> Boolean = { false },
) {
    /** Called on [dispatcher] before an item opens (a live playlist stops unless it's its own, feature 006). */
    internal var beforeOpen: ((itemId: String) -> Unit)? = null

    /** Live sessions by item id. Read and changed only on [dispatcher]. */
    private val sessions = mutableMapOf<String, ViewingSession>()

    /** Set when the core closes; sessions still held by a viewer then write nothing (Erase, restart). */
    @Volatile
    internal var isClosed = false
        private set

    internal fun now(): Long = clock.now().toEpochMilliseconds()

    /**
     * Opens [itemId]: when it can be opened, records "opened" at [at] and returns its session. While
     * that session is open, opening again returns it as [OpenResult.Reopened] and records nothing.
     */
    @Throws(Exception::class)
    suspend fun open(
        itemId: String,
        at: Long = now(),
    ): OpenResult =
        withContext(dispatcher) {
            if (isClosed) return@withContext OpenResult.NotFound
            beforeOpen?.invoke(itemId)
            sessions[itemId]?.let { return@withContext OpenResult.Reopened(it) }
            val result =
                storageWrite(isCorruption, { OpenResult.Failed(it) }) {
                    val item =
                        connection.database.contentItemQueries
                            .selectById(itemId)
                            .executeAsOneOrNull()
                            ?.toDomain()
                    if (item == null || item.deletedAt != null) OpenResult.NotFound else openLive(item, at)
                }
            val viewer = (result as? OpenResult.Opened)?.session?.plan
            coreLog.i { "Open: ${result::class.simpleName} ${viewer?.let { it::class.simpleName }.orEmpty()}" }
            result
        }

    private fun openLive(
        item: ContentItem,
        at: Long,
    ): OpenResult {
        if (item.kind == ItemKind.Show) return OpenResult.Show(item.id)
        val plan = planFor(item)
        if (plan is ViewerPlan.NotOpenable) return OpenResult.NotOpenable(plan.reason)
        val profile = SourceProfiles.forSource(item.source)
        if (profile.keepsListeningRecord) {
            connection.database.engagementEventQueries.insert(
                Validation
                    .validate(EngagementEvent(Validation.newId(), item.id, EventType.Opened, at, null, false, at))
                    .toRow(),
            )
        }
        val session = ViewingSession(this, item.id, item.kind, profile, plan)
        sessions[item.id] = session
        return OpenResult.Opened(session)
    }

    /** The viewer for a live item (FR-002, FR-003, research R8). */
    internal fun planFor(item: ContentItem): ViewerPlan {
        val url = item.url
        return when {
            item.kind == ItemKind.LocalMedia || url == null ->
                ViewerPlan.NotOpenable(NotOpenableReason.LOCAL_FILE_NOT_SUPPORTED_YET)
            item.availability == Availability.Unavailable -> ViewerPlan.NotOpenable(NotOpenableReason.UNAVAILABLE)
            !isWebAddress(url) -> ViewerPlan.NotOpenable(NotOpenableReason.NOT_A_WEB_ADDRESS)
            else -> SourceProfiles.forSource(item.source).viewerFor(item, context)
        }
    }

    /**
     * The core is closing (shutdown, Erase, restart): every open session is dropped without writing,
     * since its library connection is about to close. Runs on [dispatcher] in the app; tests may call
     * it directly once nothing else runs.
     */
    internal fun closeAll() {
        isClosed = true
        sessions.values.forEach { it.abandon() }
        sessions.clear()
    }

    /** Called on [dispatcher] when a session closes. */
    internal fun closed(session: ViewingSession) {
        if (sessions[session.itemId] === session) sessions.remove(session.itemId)
    }

    internal companion object {
        /** Only `http`/`https` with a host and no credentials is ever opened (FR-003). */
        fun isWebAddress(url: String): Boolean {
            val parts = LinkNormalizer.parse(url) ?: return false
            return parts.scheme in setOf("http", "https") && parts.userInfo == null && Validation.isAllowedUrl(url)
        }
    }
}
