package app.metime.android.debug

import android.content.Context
import androidx.core.content.edit

/** Debug-only overrides, kept in their own preferences file (never in release builds). */
object DebugSettings {
    private const val FILE = "metime-debug"
    private const val CLOCK_OFFSET_HOURS = "clock_offset_hours"
    private const val SIMULATED_STARTUP = "simulated_startup"
    private const val MIGRATION_FAILURE = "simulate_migration_failure"
    private const val FEED_ERROR = "simulate_feed_error"

    /** The Library's first page read fails once (feature 002 T037). */
    const val FEED_ERROR_FIRST = "first"

    /** The Library's first later page read fails once. */
    const val FEED_ERROR_LATER = "later"

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun clockOffsetHours(context: Context): Long = prefs(context).getLong(CLOCK_OFFSET_HOURS, 0)

    fun setClockOffsetHours(
        context: Context,
        hours: Long,
    ) = prefs(context).edit(commit = true) { putLong(CLOCK_OFFSET_HOURS, hours) }

    fun simulatedStartup(context: Context): String? = prefs(context).getString(SIMULATED_STARTUP, null)

    fun setSimulatedStartup(
        context: Context,
        state: String?,
    ) = prefs(context).edit(commit = true) { putString(SIMULATED_STARTUP, state) }

    fun simulateMigrationFailure(context: Context): Boolean = prefs(context).getBoolean(MIGRATION_FAILURE, false)

    fun setSimulateMigrationFailure(
        context: Context,
        enabled: Boolean,
    ) = prefs(context).edit(commit = true) { putBoolean(MIGRATION_FAILURE, enabled) }

    fun simulatedFeedError(context: Context): String? = prefs(context).getString(FEED_ERROR, null)

    fun setSimulatedFeedError(
        context: Context,
        which: String?,
    ) = prefs(context).edit(commit = true) { putString(FEED_ERROR, which) }

    fun reset(context: Context) = prefs(context).edit(commit = true) { clear() }
}
