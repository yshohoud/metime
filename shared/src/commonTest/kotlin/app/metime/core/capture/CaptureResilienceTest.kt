package app.metime.core.capture

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.fakes.testDriverFactory
import app.metime.core.fakes.testFileSystem
import app.metime.core.platform.DatabaseDriverFactory
import kotlinx.coroutines.test.runTest
import okio.FileNotFoundException
import okio.FileSystem
import okio.ForwardingFileSystem
import okio.Path
import okio.Source
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Feature 003 batch 2 review H1, H2, M1: shares confirmed as saved are never lost or set aside wrongly. */
class CaptureResilienceTest {
    /** Fails item inserts with [message] while [failures] > 0. */
    private class FailingInserts(
        private val real: DatabaseDriverFactory,
    ) : DatabaseDriverFactory {
        var failures = 0
        var message = "[SQLITE_BUSY] database is locked"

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
                    if (failures > 0 && sql.trimStart().startsWith("INSERT INTO content_item", ignoreCase = true)) {
                        failures--
                        error(message)
                    }
                    return delegate.execute(identifier, sql, parameters, binders)
                }
            }
        }
    }

    private val drivers = FailingInserts(testDriverFactory())
    private val cores = mutableListOf<AppCore>()

    @AfterTest
    fun tearDown() = cores.forEach { it.close() }

    private fun core(platform: TestPlatformServices) = AppCore(platform.services).also { cores += it }

    @Test
    fun aBusyLibraryLeavesTheShareWaitingNotSetAside() =
        runTest {
            val platform = TestPlatformServices(drivers = drivers)
            val core = core(platform)
            assertIs<StartupState.Ready>(core.start())
            core.capture.inbox.write(SharePayload(text = "https://example.com/a"))
            drivers.failures = 1
            val report = core.capture.drainInbox()
            assertEquals(1, report.waiting)
            assertEquals(0, core.capture.setAsideCount())
            assertEquals(1, core.capture.drainInbox().applied, "applied on the next drain")
        }

    @Test
    fun aShareThatKeepsFailingIsSetAsideAfterSeveralTriesAndCounted() =
        runTest {
            val platform = TestPlatformServices(drivers = drivers)
            val core = core(platform)
            assertIs<StartupState.Ready>(core.start())
            core.capture.inbox.write(SharePayload(text = "https://example.com/a"))
            drivers.message = "something nobody expected"
            drivers.failures = 100
            repeat(CaptureService.MAX_APPLY_FAILURES - 1) {
                core.capture.drainInbox()
                assertEquals(0, core.capture.setAsideCount(), "still waiting after ${it + 1} tries")
            }
            core.capture.drainInbox()
            assertEquals(1, core.capture.setAsideCount())
            assertTrue(
                core.capture.inbox
                    .pending()
                    .isEmpty(),
            )
        }

    @Test
    fun anEntryThatDisappearsDuringTheStartupDrainDoesntStopStartup() =
        runTest {
            val first = TestPlatformServices()
            core(first).capture.inbox.write(SharePayload(text = "https://example.com/a"))
            // Another process applies and removes the entry between listing and reading it.
            val vanishing =
                object : ForwardingFileSystem(testFileSystem) {
                    override fun source(file: Path): Source {
                        if (file.parent?.name == "inbox") throw FileNotFoundException("gone")
                        return super.source(file)
                    }
                }
            val platform = TestPlatformServices(root = first.root, fileSystem = vanishing)
            assertIs<StartupState.Ready>(core(platform).start())
        }

    @Test
    fun aPictureThatCantBeStoredDoesntTurnASaveIntoAFailure() =
        runTest {
            val platform = TestPlatformServices()
            val core = core(platform)
            assertIs<StartupState.Ready>(core.start())
            // The pictures folder can't be created: a file is in its way.
            FileSystem.SYSTEM.write(platform.locations.picturesDir) { writeUtf8("x") }
            val outcome =
                core.capture.capture(
                    SharePayload(
                        url = "https://example.com/a",
                        preview = SharedPreview(null, "IMG-p".encodeToByteArray()),
                    ),
                )
            assertIs<CaptureOutcome.Saved>(outcome)
            assertTrue(
                core.capture.inbox
                    .pending()
                    .isEmpty(),
            )
        }

    /** T076a (invariant 6): the user is told once about shares set aside, then not again for the same ones. */
    @Test
    fun theUserIsToldAboutSetAsideSharesOnce() =
        runTest {
            val platform = TestPlatformServices(drivers = drivers)
            val core = core(platform)
            assertIs<StartupState.Ready>(core.start())
            assertEquals(0, core.capture.unseenSetAside())
            drivers.message = "something nobody expected"
            drivers.failures = 1_000
            repeat(2) { n ->
                core.capture.inbox.write(SharePayload(text = "https://example.com/$n"))
                repeat(CaptureService.MAX_APPLY_FAILURES) { core.capture.drainInbox() }
            }
            assertEquals(2, core.capture.unseenSetAside())
            core.capture.acknowledgeSetAside(seen = 2)
            assertEquals(0, core.capture.unseenSetAside(), "not told again")
            assertEquals(2, core.capture.setAsideCount(), "the entries are still kept")

            core.capture.inbox.write(SharePayload(text = "https://example.com/later"))
            repeat(CaptureService.MAX_APPLY_FAILURES) { core.capture.drainInbox() }
            assertEquals(1, core.capture.unseenSetAside(), "only the new one")
        }

    /** Batch 5 review: a share set aside while the notice is on screen is still reported. */
    @Test
    fun dismissingTheNoticeOnlyCoversTheSharesItShowed() =
        runTest {
            val platform = TestPlatformServices(drivers = drivers)
            val core = core(platform)
            assertIs<StartupState.Ready>(core.start())
            drivers.message = "something nobody expected"
            drivers.failures = 1_000
            core.capture.inbox.write(SharePayload(text = "https://example.com/first"))
            repeat(CaptureService.MAX_APPLY_FAILURES) { core.capture.drainInbox() }
            val shown = core.capture.unseenSetAside()
            assertEquals(1, shown)
            // Another is set aside while the notice is on screen, then the user dismisses it.
            core.capture.inbox.write(SharePayload(text = "https://example.com/second"))
            repeat(CaptureService.MAX_APPLY_FAILURES) { core.capture.drainInbox() }
            core.capture.acknowledgeSetAside(seen = shown)
            assertEquals(1, core.capture.unseenSetAside(), "the second is still to be reported")
        }
}
