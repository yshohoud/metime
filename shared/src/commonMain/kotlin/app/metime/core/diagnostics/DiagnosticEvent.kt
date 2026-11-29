package app.metime.core.diagnostics

/**
 * A diagnostics event in the shape the scrubber works on. Each platform bridge copies the SDK's
 * event into this, scrubs it, and copies the result back before anything is sent (FR-025).
 */
data class DiagnosticEvent(
    val message: String?,
    val exceptions: List<Exception> = emptyList(),
    val breadcrumbs: List<String> = emptyList(),
    val tags: Map<String, String> = emptyMap(),
    val extras: Map<String, String> = emptyMap(),
    val userId: String? = null,
    val ipAddress: String? = null,
    val device: Device? = null,
) {
    data class Exception(
        val type: String,
        val value: String,
        val frames: List<Frame> = emptyList(),
    )

    /** A stack frame. [fileName] is the source file (code, kept); [absolutePath] is removed. */
    data class Frame(
        val function: String,
        val fileName: String?,
        val absolutePath: String?,
    )

    /** Kept: what helps fix a crash without saying anything about the person. */
    data class Device(
        val model: String,
        val osVersion: String,
        val appVersion: String,
    )
}
