package app.metime.android.shell

/**
 * Keeps the splash screen up for [SPLASH_HOLD_MS] after startup finishes, once per process: opening
 * MeTime again while it's still running, rotating or restarting the core doesn't wait. A process started
 * for a share or a background lookup still holds the first time the app is opened.
 */
class SplashHold(
    private val nowMillis: () -> Long,
) {
    private var readyAt: Long? = null
    private var over = false

    /** Whether the splash screen stays for this frame, given where startup is. */
    fun keeps(stage: SplashStage): Boolean =
        when (stage) {
            SplashStage.Starting -> true
            SplashStage.Message -> {
                over = true
                false
            }
            SplashStage.Ready -> {
                val since = readyAt ?: nowMillis().also { readyAt = it }
                if (nowMillis() - since >= SPLASH_HOLD_MS) over = true
                !over
            }
        }

    companion object {
        const val SPLASH_HOLD_MS = 1_000L
    }
}

/** Where startup is, as far as the splash screen cares. */
enum class SplashStage {
    Starting,

    /** The library is open and the main areas can show. */
    Ready,

    /** A repair's progress or a failure: shown at once, never held back. */
    Message,
}
