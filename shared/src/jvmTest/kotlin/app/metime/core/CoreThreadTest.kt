package app.metime.core

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.fakes.testDriverFactory
import app.metime.core.navigation.Area
import app.metime.core.platform.DatabaseDriverFactory
import kotlinx.coroutines.runBlocking
import okio.Path
import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Clock

/** T123: library work runs on the core's own thread, never the caller's (the main thread on iOS). */
class CoreThreadTest {
    @Test
    fun navigationAndSettingsWritesLeaveTheCallersThread() =
        runBlocking {
            val writers = Collections.synchronizedList(mutableListOf<Thread>())
            val platform = TestPlatformServices(drivers = RecordingDrivers(testDriverFactory(), writers))
            val core = AppCore(platform.services)
            assertIs<StartupState.Ready>(core.start())
            writers.clear()
            val caller = Thread.currentThread()

            core.navigation.recordArea(Area.PLAYLISTS)
            core.navigation.recordBackgrounded(Area.PLAYLISTS)
            core.settings.setCrashReports(enabled = true, consentedAt = Clock.System.now())
            core.libraryCounts()

            assertTrue(writers.isNotEmpty())
            assertTrue(writers.none { it == caller }, "library writes ran on the caller's thread")
            core.close()
        }

    private class RecordingDrivers(
        private val real: DatabaseDriverFactory,
        private val writers: MutableList<Thread>,
    ) : DatabaseDriverFactory {
        override fun open(
            db: Path,
            foreignKeys: Boolean,
        ): SqlDriver {
            val delegate = real.open(db, foreignKeys)
            return object : SqlDriver by delegate {
                override fun execute(
                    identifier: Int?,
                    sql: String,
                    parameters: Int,
                    binders: (SqlPreparedStatement.() -> Unit)?,
                ): QueryResult<Long> {
                    writers += Thread.currentThread()
                    return delegate.execute(identifier, sql, parameters, binders)
                }
            }
        }
    }
}
