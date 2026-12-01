package app.metime.core.capture

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.fakes.testDriverFactory
import app.metime.core.platform.DatabaseDriverFactory
import kotlinx.coroutines.test.runTest
import okio.Path
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * T025, SC-003: 1,000 shares (many repeated) with failures injected while saving. Every share
 * reported as saved, already saved or queued is in the library after a final drain, and no link
 * ever becomes two items.
 */
class CaptureDurabilityTest {
    private val random = Random(20261130)

    /** Fails the next write to the library like a full disk when [armed] is set. */
    private class FlakyDrivers(
        private val real: DatabaseDriverFactory,
    ) : DatabaseDriverFactory {
        var armed = false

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
                    val write = sql.trimStart().let { it.startsWith("INSERT", true) || it.startsWith("UPDATE", true) }
                    if (armed && write) {
                        armed = false
                        error("[SQLITE_FULL] database or disk is full")
                    }
                    return delegate.execute(identifier, sql, parameters, binders)
                }
            }
        }
    }

    private val drivers = FlakyDrivers(testDriverFactory())
    private val platform = TestPlatformServices(drivers = drivers)
    private val core = AppCore(platform.services)

    @AfterTest
    fun tearDown() = core.close()

    @Test
    fun noConfirmedShareIsLostAndNoLinkBecomesTwoItems() =
        runTest(timeout = 5.minutes) {
            check(core.start() is StartupState.Ready)
            val links = (1..300).map { "https://example.com/article/$it" }
            val confirmed = mutableSetOf<String>()
            repeat(1_000) { n ->
                val link = links[random.nextInt(links.size)]
                // Some shares come back in another form of the same link.
                val shared = if (n % 7 == 0) "$link?utm_source=share" else link
                when (random.nextInt(4)) {
                    0 -> drivers.armed = true // a write fails mid-transaction
                    1 -> {
                        // The app stops after the commit, before the inbox file is deleted.
                        val entry = core.capture.inbox.write(SharePayload(text = shared))
                        core.capture.apply(entry)
                        core.capture.inbox.restore(entry)
                        confirmed += link
                        return@repeat
                    }
                    else -> Unit
                }
                when (core.capture.capture(SharePayload(text = shared))) {
                    is CaptureOutcome.Saved, is CaptureOutcome.AlreadySaved, CaptureOutcome.Queued -> confirmed += link
                    else -> Unit
                }
                drivers.armed = false
            }
            core.capture.drainInbox()

            val items =
                core.connection.database.contentItemQueries
                    .listBySavedAt(10_000, 0)
                    .executeAsList()
            val urls = items.map { it.url }
            assertEquals(urls.size, urls.toSet().size, "no link is saved twice")
            assertTrue(confirmed.all { it in urls }, "missing: ${confirmed - urls.toSet()}")
            assertTrue(
                core.capture.inbox
                    .pending()
                    .isEmpty(),
                "nothing is left waiting",
            )
        }
}
