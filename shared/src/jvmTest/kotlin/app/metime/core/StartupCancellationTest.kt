package app.metime.core

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import app.metime.core.fakes.LibraryFixtures
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.fakes.testDriverFactory
import app.metime.core.platform.DatabaseDriverFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okio.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** T121: cancelling the caller of start() mid-repair doesn't lose the repair or its report. */
class StartupCancellationTest {
    @Test
    fun cancelledStartStillFinishesAndKeepsTheReport() =
        runBlocking {
            val platform = TestPlatformServices()
            val setup = AppCore(platform.services)
            assertIs<StartupState.Ready>(setup.start())
            LibraryFixtures.populate(setup.connection, items = 200)
            setup.close()
            val db = platform.locations.libraryDb
            val pages =
                (
                    platform.services.fileSystem
                        .metadata(db)
                        .size!! / 4096
                ).toInt()
            LibraryFixtures.damagePages(platform.services.fileSystem, db, pages / 2, pages / 2 + 3)

            val repairing = CountDownLatch(1)
            val release = CountDownLatch(1)
            val opens = AtomicInteger()
            val gated =
                TestPlatformServices(
                    root = platform.root,
                    drivers = GatedDrivers(testDriverFactory(), repairing, release, opens),
                )
            val core = AppCore(gated.services)

            val job = launch(Dispatchers.Default) { core.start() }
            assertTrue(repairing.await(10, TimeUnit.SECONDS), "repair started")
            job.cancel()
            release.countDown()
            job.cancelAndJoin()

            val state = assertIs<StartupState.LibraryRecovered>(core.start())
            assertTrue(state.report.recovered.items > 0)
            val opensAfterFirstStart = opens.get()
            core.start()
            assertEquals(opensAfterFirstStart, opens.get(), "the library is opened once, not again")
            core.close()
        }

    /** Pauses the repair's first read of the damaged copy until the test releases it. */
    private class GatedDrivers(
        private val real: DatabaseDriverFactory,
        private val repairing: CountDownLatch,
        private val release: CountDownLatch,
        private val opens: AtomicInteger,
    ) : DatabaseDriverFactory {
        override fun open(
            db: Path,
            foreignKeys: Boolean,
        ): SqlDriver {
            opens.incrementAndGet()
            val delegate = real.open(db, foreignKeys)
            if (!db.name.startsWith("repair-")) return delegate
            return object : SqlDriver by delegate {
                override fun <R> executeQuery(
                    identifier: Int?,
                    sql: String,
                    mapper: (SqlCursor) -> QueryResult<R>,
                    parameters: Int,
                    binders: (SqlPreparedStatement.() -> Unit)?,
                ): QueryResult<R> {
                    if (sql.contains("BETWEEN")) {
                        repairing.countDown()
                        release.await(10, TimeUnit.SECONDS)
                    }
                    return delegate.executeQuery(identifier, sql, mapper, parameters, binders)
                }
            }
        }
    }
}
