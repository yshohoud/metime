package app.metime.core.platform

import app.metime.core.fakes.newTestRoot
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Feature 003 review M6: the app's exclusive hold keeps the Share Extension's shared hold out. */
class FileLibraryLockTest {
    private val lock = FileLibraryLock(newTestRoot() / "library.lock", waitMillis = 300)

    @Test
    fun aSharedHoldIsRefusedWhileTheLockIsHeldExclusively() {
        lock.exclusive { assertNull(lock.tryShared(), "the extension waits for the app") }
        val shared = assertNotNull(lock.tryShared(), "free again afterwards")
        assertNotNull(lock.tryShared(), "several shared holders are fine")
        shared.close()
    }

    /** Re-review M3: a shared holder that never lets go can't make the app wait forever. */
    @Test
    fun theAppWaitsOnlyBrieflyForASharedHolder() {
        val shared = assertNotNull(lock.tryShared())
        val started =
            kotlin.time.TimeSource.Monotonic
                .markNow()
        val ran = lock.exclusive { true }
        kotlin.test.assertTrue(ran)
        kotlin.test.assertTrue(started.elapsedNow().inWholeMilliseconds < WAIT_BOUND_MILLIS)
        shared.close()
    }

    private companion object {
        /** Well above the lock's 300 ms wait, far below "forever". */
        const val WAIT_BOUND_MILLIS = 2_000
    }
}
