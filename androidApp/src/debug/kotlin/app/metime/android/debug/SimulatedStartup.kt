package app.metime.android.debug

import app.metime.core.RecoveryReport
import app.metime.core.StartupProgress
import app.metime.core.StartupState
import app.metime.core.TableCounts
import kotlin.time.Clock

/** Startup states the debug menu and UI tests can force (T038, T051). */
object SimulatedStartup {
    const val LOW_STORAGE = "low-storage"
    const val MIGRATION_FAILED = "migration-failed"
    const val REPAIRING = "repairing"
    const val RECOVERED = "recovered"
    const val RECOVERED_EMPTY = "recovered-empty"
    const val COULDNT_START = "couldnt-start"

    val all = listOf(LOW_STORAGE, MIGRATION_FAILED, REPAIRING, RECOVERED, RECOVERED_EMPTY, COULDNT_START)

    /** Simulations that take over the whole screen; they last one session (T130). */
    val blocking = setOf(MIGRATION_FAILED, REPAIRING, COULDNT_START)

    fun state(name: String?): StartupState? =
        when (name) {
            LOW_STORAGE -> StartupState.ReadyLowStorage(freeBytes = 20L * 1024 * 1024)
            MIGRATION_FAILED -> StartupState.MigrationFailed(fromVersion = 1, toVersion = 2)
            RECOVERED ->
                StartupState.LibraryRecovered(
                    RecoveryReport(
                        quarantinedAt = Clock.System.now(),
                        recovered = TableCounts(items = 120, notes = 45, playlists = 3, playlistEntries = 60),
                        skipped = TableCounts(items = 7),
                        timedOut = false,
                    ),
                )
            RECOVERED_EMPTY ->
                StartupState.LibraryRecovered(
                    RecoveryReport(Clock.System.now(), TableCounts(), TableCounts(items = 12), timedOut = false),
                )
            else -> null
        }

    fun progress(name: String?): StartupProgress? = if (name == REPAIRING) StartupProgress(1_200, 4_000) else null
}
