package app.metime.android.settings

/** What the Settings screen shows (FR-016). Kept separate from the core so screenshots can render it. */
data class SettingsState(
    val crashReports: Boolean = false,
    val usageDiagnostics: Boolean = false,
    /** Null until the first total arrives. */
    val storageBytes: Long? = null,
    val storageFinal: Boolean = false,
    val version: String = "",
    val build: String = "",
)

/** What the user can do on the Settings screen. */
interface SettingsActions {
    /** [consentedAtMillis] is when the user confirmed the disclosure; null when turning off. */
    fun setCrashReports(
        enabled: Boolean,
        consentedAtMillis: Long?,
    )

    fun setUsageDiagnostics(
        enabled: Boolean,
        consentedAtMillis: Long?,
    )

    fun export()

    fun erase()

    fun openLicenses()
}
