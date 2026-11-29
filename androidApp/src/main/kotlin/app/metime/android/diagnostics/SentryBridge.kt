package app.metime.android.diagnostics

import android.content.Context
import android.util.Log
import androidx.annotation.VisibleForTesting
import app.metime.core.diagnostics.DiagnosticEvent
import app.metime.core.diagnostics.DiagnosticsScrubber
import app.metime.core.platform.DiagnosticsBridge
import app.metime.core.platform.DiagnosticsConfig
import io.sentry.Sentry
import io.sentry.SentryBaseEvent
import io.sentry.SentryEvent
import io.sentry.SentryOptions
import io.sentry.android.core.SentryAndroid
import io.sentry.android.core.SentryAndroidOptions
import io.sentry.protocol.Message
import io.sentry.protocol.SentryTransaction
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

    @Volatile private var requested = false

    /** True while the SDK is running. */
    val isStarted: Boolean get() = config != null

    /**
     * True once the core asked to start, even when this build has no DSN, so the no-network test
     * catches a start request in builds that couldn't send anything (T154).
     */
    val wasStartRequested: Boolean get() = requested

    override fun start(config: DiagnosticsConfig) {
        requested = true
        if (dsn.isBlank()) return
        // Crash handlers are set at init, so a change of choice means a fresh start.
        if (this.config != null) closeWithoutSending()
        this.config = config
        try {
            SentryAndroid.init(context) { options -> configure(options, config) }
        } catch (e: IllegalArgumentException) {
            // A malformed DSN: diagnostics stay off; the app carries on (T145).
            this.config = null
            Log.w(TAG, "Diagnostics couldn't start: ${e::class.simpleName}")
        }
    }

    override fun stop() {
        requested = false
        if (config != null) {
            config = null
            closeWithoutSending()
        }
        // Delete events that were queued but not yet sent, and Sentry's own install ID, so a later
        // opt-in can't be linked to this one (T140, T143). Also after Erase.
        listOf(File(context.cacheDir, SENTRY_CACHE_DIR), File(context.filesDir, SENTRY_INSTALLATION_FILE)).forEach {
            if (it.exists() && !it.deleteRecursively()) Log.w(TAG, "Couldn't delete diagnostics data")
        }
    }

    /**
     * Closes the SDK without uploading what's queued: the transport gate reports "offline" once
     * [config] is cleared, and the shutdown doesn't wait to flush (T143).
     */
    private fun closeWithoutSending() {
        val previous = config
        config = null
        Sentry.close()
        config = previous
    }

    @VisibleForTesting
    internal fun configure(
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
        // Nothing queued is sent once the user turns diagnostics off (T143).
        options.setTransportGate { this.config != null }
        options.shutdownTimeoutMillis = 0
        options.isEnableUserInteractionTracing = false
        options.isEnableUserInteractionBreadcrumbs = false
        options.flushTimeoutMillis = 0
        options.beforeSend = SentryOptions.BeforeSendCallback { event, _ -> filter(event, config) }
        // Performance data goes through the same filter and scrubbing as events (T140).
        options.beforeSendTransaction =
            SentryOptions.BeforeSendTransactionCallback { transaction, _ -> filter(transaction, config) }
    }

    private fun filter(
        transaction: SentryTransaction,
        config: DiagnosticsConfig,
    ): SentryTransaction? {
        if (!config.usageDiagnostics) return null
        transaction.stripIdentity()
        transaction.tags?.toMap()?.forEach { (key, value) -> transaction.setTag(key, scrubValue(key, value)) }
        transaction.extras?.toMap()?.forEach { (key, value) ->
            transaction.setExtra(key, scrubValue(key, value.toString()))
        }
        // Only launch and screen-load timings are kept (what the disclosure names). Their descriptions
        // are code names; any other span could describe a file or a request.
        transaction.spans.removeAll { span -> KEPT_SPAN_OPS.none { span.op.startsWith(it) } }
        transaction.spans.forEach { it.data?.clear() }
        transaction.setTag(INSTALL_ID_TAG, config.installId)
        return transaction
    }

    private fun scrubValue(
        key: String,
        value: String,
    ): String =
        DiagnosticsScrubber.scrub(DiagnosticEvent(message = null, tags = mapOf(key to value))).tags.getValue(key)

    private fun filter(
        event: SentryEvent,
        config: DiagnosticsConfig,
    ): SentryEvent? {
        val wanted = if (event.isCrashed) config.crashReports else config.usageDiagnostics
        if (!wanted) return null
        event.applyScrubbed(DiagnosticsScrubber.scrub(event.toDiagnosticEvent()))
        event.stripIdentity()
        // The random install ID is added after scrubbing (it looks like an ID, which the scrubber removes).
        event.setTag(INSTALL_ID_TAG, config.installId)
        return event
    }

    private companion object {
        const val TAG = "MeTime"
        const val SENTRY_CACHE_DIR = "sentry"
        val KEPT_SPAN_OPS = listOf("app.start", "ui.load", "activity.load")

        /** Where Sentry keeps its own install ID (files/INSTALLATION). */
        const val SENTRY_INSTALLATION_FILE = "INSTALLATION"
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

/** Removes every identifier Sentry adds itself: the user (its install ID), request, server and device ID (T140). */
internal fun SentryBaseEvent.stripIdentity() {
    user = null
    request = null
    serverName = null
    contexts.device?.id = null
}
