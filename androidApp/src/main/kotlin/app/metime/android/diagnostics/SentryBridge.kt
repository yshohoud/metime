package app.metime.android.diagnostics

import android.content.Context
import android.util.Log
import app.metime.core.diagnostics.DiagnosticEvent
import app.metime.core.diagnostics.DiagnosticsScrubber
import app.metime.core.platform.DiagnosticsBridge
import app.metime.core.platform.DiagnosticsConfig
import io.sentry.Sentry
import io.sentry.SentryEvent
import io.sentry.SentryOptions
import io.sentry.android.core.SentryAndroid
import io.sentry.android.core.SentryAndroidOptions
import io.sentry.protocol.Message
import java.io.File

/**
 * Opt-in crash reports and usage diagnostics through Sentry (T078, research.md R11). Sentry's
 * automatic start is removed from the manifest, so the SDK runs only between [start] and [stop].
 * Every event is filtered to what the user agreed to and scrubbed before sending (FR-025).
 */
class SentryBridge(
    private val context: Context,
    private val dsn: String,
) : DiagnosticsBridge {
    @Volatile private var config: DiagnosticsConfig? = null

    /** True while the SDK is running (used by the no-network test, T075). */
    val isStarted: Boolean get() = config != null

    override fun start(config: DiagnosticsConfig) {
        if (dsn.isBlank()) return
        // Crash handlers are set at init, so a change of choice means a fresh start.
        if (this.config != null) Sentry.close()
        this.config = config
        SentryAndroid.init(context) { options -> configure(options, config) }
    }

    override fun stop() {
        if (config == null) return
        config = null
        Sentry.close()
        // Delete events that were queued but not yet sent.
        val outbox = File(context.cacheDir, SENTRY_CACHE_DIR)
        if (outbox.exists() && !outbox.deleteRecursively()) {
            Log.w(TAG, "Couldn't delete all queued diagnostics events")
        }
    }

    private fun configure(
        options: SentryAndroidOptions,
        config: DiagnosticsConfig,
    ) {
        options.dsn = dsn
        options.cacheDirPath = File(context.cacheDir, SENTRY_CACHE_DIR).path
        options.isSendDefaultPii = false
        options.isEnableUncaughtExceptionHandler = config.crashReports
        options.isAnrEnabled = config.crashReports
        options.tracesSampleRate = if (config.usageDiagnostics) TRACES_SAMPLE_RATE else null
        options.isEnableAutoSessionTracking = false
        options.isAttachScreenshot = false
        options.isAttachViewHierarchy = false
        // Breadcrumbs from the system and the UI can carry content; none are collected.
        options.maxBreadcrumbs = 0
        options.beforeSend = SentryOptions.BeforeSendCallback { event, _ -> filter(event, config) }
    }

    private fun filter(
        event: SentryEvent,
        config: DiagnosticsConfig,
    ): SentryEvent? {
        val wanted = if (event.isCrashed) config.crashReports else config.usageDiagnostics
        if (!wanted) return null
        event.applyScrubbed(DiagnosticsScrubber.scrub(event.toDiagnosticEvent()))
        // The random install ID is added after scrubbing (it looks like an ID, which the scrubber removes).
        event.setTag(INSTALL_ID_TAG, config.installId)
        return event
    }

    private companion object {
        const val TAG = "MeTime"
        const val SENTRY_CACHE_DIR = "sentry"
        const val INSTALL_ID_TAG = "install_id"
        const val TRACES_SAMPLE_RATE = 0.2
    }
}

internal fun SentryEvent.toDiagnosticEvent(): DiagnosticEvent =
    DiagnosticEvent(
        message = message?.formatted ?: message?.message,
        exceptions =
            exceptions.orEmpty().map { e ->
                DiagnosticEvent.Exception(
                    type = e.type.orEmpty(),
                    value = e.value.orEmpty(),
                    frames =
                        e.stacktrace?.frames.orEmpty().map { f ->
                            DiagnosticEvent.Frame(f.function.orEmpty(), f.filename, f.absPath)
                        },
                )
            },
        breadcrumbs = breadcrumbs.orEmpty().map { it.message.orEmpty() },
        tags = tags.orEmpty(),
        extras = extras.orEmpty().mapValues { it.value.toString() },
        userId = user?.id,
        ipAddress = user?.ipAddress,
    )

internal fun SentryEvent.applyScrubbed(scrubbed: DiagnosticEvent) {
    message = scrubbed.message?.let { text -> Message().apply { formatted = text } }
    exceptions.orEmpty().zip(scrubbed.exceptions).forEach { (target, clean) ->
        target.value = clean.value
        target.stacktrace?.frames.orEmpty().forEach { frame ->
            frame.absPath = null
            frame.vars = null
        }
    }
    breadcrumbs = null
    scrubbed.tags.forEach { (key, value) -> setTag(key, value) }
    scrubbed.extras.forEach { (key, value) -> setExtra(key, value) }
    user = null
    request = null
    serverName = null
}
