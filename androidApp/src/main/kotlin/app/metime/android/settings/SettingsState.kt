package app.metime.android.settings

/** What the Settings screen shows (FR-016). Kept separate from the core so screenshots can render it. */
data class SettingsState(
    val crashReports: Boolean = true,
    val usageDiagnostics: Boolean = true,
    /** Null until the first total arrives. */
    val storageBytes: Long? = null,
    val storageFinal: Boolean = false,
    val version: String = "",
    val build: String = "",
    /** Feature 004 (FR-055): items open in their source app instead of in MeTime. On by default. */
    val openInSourceApp: Boolean = true,
    /** Play next automatically: playlists move on, and a show's next newer episode follows. On by default. */
    val autoPlayNext: Boolean = true,
    /**
     * Feature 007: the Music section ("Find album covers online") shows where the app offers music
     * albums and the build may look covers up (BuildVariantHooks.MUSIC_COVERS_ONLINE_ALLOWED).
     */
    val showMusic: Boolean = false,
    /** Find album covers online (constitution III, "Album covers for local music"). On by default. */
    val musicCoversOnline: Boolean = true,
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

    fun setOpenInSourceApp(enabled: Boolean)

    fun setAutoPlayNext(enabled: Boolean)

    fun setMusicCoversOnline(enabled: Boolean) = Unit

    fun export()

    fun erase()

    fun openLicenses()
}
