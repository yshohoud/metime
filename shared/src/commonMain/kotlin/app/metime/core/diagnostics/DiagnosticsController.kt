package app.metime.core.diagnostics

import app.metime.core.logging.coreLog
import app.metime.core.platform.DiagnosticsConfig
import app.metime.core.platform.PlatformServices
import app.metime.core.settings.Settings
import okio.IOException
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * Starts and stops diagnostics capture to match the privacy settings (T077, research.md R11). The
 * SDK is never started while both settings are off. The random install ID in
 * `diagnostics/install-id` is created on the first opt-in and deleted when both are turned off, so
 * a later opt-in can't be linked to the earlier one.
 */
class DiagnosticsController internal constructor(
    private val platform: PlatformServices,
) {
    private var applied: DiagnosticsConfig? = null

    /** Called with the stored settings when the library opens, and after every change. */
    fun apply(settings: Settings) {
        val crash = settings.crashReports.enabled
        val usage = settings.usageDiagnostics.enabled
        if (!crash && !usage) {
            stopAll()
            return
        }
        val id =
            try {
                installId()
            } catch (e: IOException) {
                // Fail closed: an optional feature never stops the app opening (T145).
                coreLog.w { "Diagnostics stay off: no install ID (${e::class.simpleName})" }
                stopAll()
                return
            }
        val config = DiagnosticsConfig(crashReports = crash, usageDiagnostics = usage, installId = id)
        if (config != applied) {
            platform.diagnostics.start(config)
            applied = config
        }
    }

    /**
     * Stops capture and deletes the install ID. Always tells the bridge, which is idempotent: the
     * SDK may have been started by an earlier core in the same process (T145).
     */
    fun stopAll() {
        platform.diagnostics.stop()
        applied = null
        deleteInstallId()
    }

    private fun installId(): String {
        val file = platform.locations.installIdFile
        val fs = platform.fileSystem
        if (fs.exists(file)) {
            val stored = fs.read(file) { readUtf8() }.trim()
            if (stored.isNotEmpty()) return stored
        }
        val id = newId()
        fs.createDirectories(file.parent!!)
        fs.write(file) { writeUtf8(id) }
        return id
    }

    private fun deleteInstallId() {
        try {
            platform.fileSystem.delete(platform.locations.installIdFile, mustExist = false)
        } catch (e: IOException) {
            // Erase removes the folder anyway; capture is already off.
            coreLog.w { "Couldn't delete the install ID: ${e::class.simpleName}" }
        }
    }

    /** A random UUID (version 4) from a secure source, not derived from the device or the person. */
    @OptIn(ExperimentalUuidApi::class)
    private fun newId(): String = Uuid.random().toString()
}
