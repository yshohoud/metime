package app.metime.core.library

import app.cash.sqldelight.db.QueryResult
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.platform.BUSY_TIMEOUT_MILLIS
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * T009, research.md R11: the iOS app and its Share Extension write the same WAL library from two
 * processes, so every connection waits briefly for another's write instead of failing with
 * SQLITE_BUSY. Runs on the JVM and the iOS simulator drivers.
 */
class BusyTimeoutTest {
    @Test
    fun everyLibraryConnectionWaitsForOtherWriters() {
        val platform = TestPlatformServices()
        platform.services.fileSystem.createDirectories(platform.locations.root)
        val driver = platform.drivers.open(platform.locations.libraryDb)
        try {
            val timeout =
                driver
                    .executeQuery(null, "PRAGMA busy_timeout", { c ->
                        c.next()
                        QueryResult.Value(c.getLong(0))
                    }, 0)
                    .value
            assertEquals(BUSY_TIMEOUT_MILLIS.toLong(), timeout)
        } finally {
            driver.close()
        }
    }
}
