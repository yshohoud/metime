package app.metime.core

import kotlin.time.Instant

/** What happened when the library was opened (contracts/shared-core-api.md, Startup). */
sealed interface StartupState {
    data object Ready : StartupState

    data class ReadyLowStorage(
        val freeBytes: Long,
    ) : StartupState

    /** The library couldn't be upgraded. Previous data is kept untouched; the library isn't open. */
    data class MigrationFailed(
        val fromVersion: Int,
        val toVersion: Int,
    ) : StartupState

    /** The library was damaged and has been repaired automatically (FR-010). */
    data class LibraryRecovered(
        val report: RecoveryReport,
    ) : StartupState
}

data class RecoveryReport(
    val quarantinedAt: Instant,
    val recovered: TableCounts,
    val skipped: TableCounts,
    /** True if the 30-second repair budget ran out (research.md R4). */
    val timedOut: Boolean,
) {
    /** True when no user content (items, notes, playlists, entries, history) survived; settings alone don't count. */
    val nothingRecovered: Boolean get() = recovered.total - recovered.settings == 0
}

data class TableCounts(
    val items: Int = 0,
    val notes: Int = 0,
    val playlists: Int = 0,
    val playlistEntries: Int = 0,
    val engagementEvents: Int = 0,
    val settings: Int = 0,
) {
    val total: Int get() = items + notes + playlists + playlistEntries + engagementEvents + settings
}

/** Non-null only while a repair runs. */
data class StartupProgress(
    val rowsProcessed: Int,
    val totalRowsEstimate: Int?,
)
