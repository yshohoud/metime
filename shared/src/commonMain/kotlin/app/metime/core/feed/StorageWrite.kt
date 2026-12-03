package app.metime.core.feed

import app.metime.core.capture.CaptureFailure
import app.metime.core.library.model.ValidationException
import app.metime.core.logging.coreLog
import app.metime.core.platform.isSqliteBusy
import app.metime.core.platform.isStorageFailure

/**
 * Runs a library write [block]; a full disk, a busy or damaged library, or an older row breaking a
 * newer rule is a failure the UI shows, never a crash (feature 003 FR-031). Everything else propagates.
 */
@Suppress("TooGenericExceptionCaught") // Only the named conditions are handled; the rest propagate.
internal inline fun <T> storageWrite(
    isCorruption: (Throwable) -> Boolean,
    failed: (CaptureFailure) -> T,
    block: () -> T,
): T =
    try {
        block()
    } catch (e: ValidationException) {
        coreLog.w { "An item couldn't be changed: ${e.field} fails validation" }
        failed(CaptureFailure.STORAGE_ERROR)
    } catch (e: Exception) {
        if (!e.isStorageFailure() && !e.isSqliteBusy() && !isCorruption(e)) throw e
        coreLog.w { "An item couldn't be changed (${e::class.simpleName})" }
        val full =
            listOf("SQLITE_FULL", "disk is full", "No space left").any {
                e.message.orEmpty().contains(it, ignoreCase = true)
            }
        failed(if (full) CaptureFailure.OUT_OF_SPACE else CaptureFailure.STORAGE_ERROR)
    }
