package app.metime.core.capture

import app.metime.core.library.LibraryConnection
import app.metime.core.logging.coreLog
import app.metime.core.platform.PlatformServices
import app.metime.core.platform.isSqliteBusy
import app.metime.core.platform.isStorageFailure
import app.metime.core.playlists.PlaylistTarget
import app.metime.core.playlists.PlaylistsRepository

/**
 * Feature 006 (Story 3, research R8): the playlists chosen on the share confirmation. A share
 * applied with a choice already made goes into those playlists; a choice made just after the share
 * was applied finds its item among the last few applied. Used on the library thread only.
 */
internal class SharePlaylists(
    private val platform: PlatformServices,
) {
    /** Shares applied lately, entry id to item id. */
    private val appliedItems = LinkedHashMap<String, String>()

    /** [entry] was applied as [outcome]: remember its item, and add it where the user already chose. */
    fun applied(
        library: LibraryConnection,
        entry: CaptureInbox.Entry,
        outcome: CaptureOutcome,
    ) {
        val itemId =
            when (outcome) {
                is CaptureOutcome.Saved -> outcome.itemId
                is CaptureOutcome.AlreadySaved -> outcome.itemId
                else -> return
            }
        appliedItems[entry.id] = itemId
        while (appliedItems.size > APPLIED_KEPT) appliedItems.remove(appliedItems.keys.first())
        if (entry.playlistIds.isNotEmpty()) addBestEffort(library, itemId, entry.playlistIds)
    }

    /** A choice made after the share was applied; false when it's not among the last few. */
    fun addLate(
        library: LibraryConnection,
        entryId: String,
        playlistIds: List<String>,
    ): Boolean {
        val itemId = appliedItems[entryId] ?: return false
        add(library, itemId, playlistIds)
        return true
    }

    /** Best effort while applying: the share itself is saved, whatever happens to the playlists. */
    @Suppress("TooGenericExceptionCaught") // Only storage failures are handled; the rest is rethrown.
    private fun addBestEffort(
        library: LibraryConnection,
        itemId: String,
        playlistIds: List<String>,
    ) {
        try {
            add(library, itemId, playlistIds)
        } catch (e: Exception) {
            if (!e.isStorageFailure() && !e.isSqliteBusy()) throw e
            coreLog.w { "A shared item couldn't be added to its playlists (${e::class.simpleName})" }
        }
    }

    /** One that's gone or full is passed over (FR-013). */
    private fun add(
        library: LibraryConnection,
        itemId: String,
        playlistIds: List<String>,
    ) {
        val repository = PlaylistsRepository(library) { platform.clock.now().toEpochMilliseconds() }
        for (playlistId in playlistIds) {
            val added = repository.add(playlistId, PlaylistTarget.Item(itemId))
            coreLog.i { "Shared item to playlist: ${added::class.simpleName}" }
        }
    }

    private companion object {
        /** How many recently applied shares a late choice can still find. */
        const val APPLIED_KEPT = 16
    }
}
