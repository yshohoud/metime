package app.metime.core.platform

import app.metime.core.logging.coreLog
import kotlinx.cinterop.ExperimentalForeignApi
import okio.Path
import platform.posix.LOCK_EX
import platform.posix.LOCK_NB
import platform.posix.LOCK_SH
import platform.posix.LOCK_UN
import platform.posix.O_CREAT
import platform.posix.O_RDWR
import platform.posix.S_IRUSR
import platform.posix.S_IWUSR
import platform.posix.close
import platform.posix.flock
import platform.posix.open
import platform.posix.usleep

/**
 * [LibraryLock] across the iOS app and its Share Extension: a `flock` on `<root>/library.lock` in
 * the App Group container (feature 003 review M6). Each use opens its own descriptor, so the lock
 * also works between two users in one process. The extension holds it only while it saves, so the
 * app waits at most [waitMillis] for it; past that it goes ahead rather than hang (re-review M3).
 */
@OptIn(ExperimentalForeignApi::class)
class FileLibraryLock(
    private val file: Path,
    private val waitMillis: Long = DEFAULT_WAIT_MILLIS,
) : LibraryLock {
    override fun <T> exclusive(block: () -> T): T {
        val fd = descriptor() ?: return block() // No lock file (no container yet): nothing to share.
        try {
            if (!acquireExclusive(fd)) {
                coreLog.w { "The library lock wasn't free within $waitMillis ms; opening anyway" }
            }
            return block()
        } finally {
            flock(fd, LOCK_UN)
            close(fd)
        }
    }

    private fun acquireExclusive(fd: Int): Boolean {
        var waited = 0L
        while (flock(fd, LOCK_EX or LOCK_NB) != 0) {
            if (waited >= waitMillis) return false
            usleep((POLL_MILLIS * MICROS_PER_MILLI).toUInt())
            waited += POLL_MILLIS
        }
        return true
    }

    override fun tryShared(): AutoCloseable? {
        val fd = descriptor() ?: return null
        if (flock(fd, LOCK_SH or LOCK_NB) != 0) {
            close(fd)
            return null
        }
        return AutoCloseable {
            flock(fd, LOCK_UN)
            close(fd)
        }
    }

    private fun descriptor(): Int? {
        file.parent?.let { okio.FileSystem.SYSTEM.createDirectories(it) }
        return open(file.toString(), O_CREAT or O_RDWR, (S_IRUSR or S_IWUSR).toUShort()).takeIf { it >= 0 }
    }

    private companion object {
        const val DEFAULT_WAIT_MILLIS = 5_000L
        const val POLL_MILLIS = 50L
        const val MICROS_PER_MILLI = 1_000L
    }
}
