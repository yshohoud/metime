package app.metime.core.library

import app.metime.core.AppCore
import app.metime.core.RecoveredKind
import app.metime.core.StartupState
import app.metime.core.fakes.FaultyDriverFactory
import app.metime.core.fakes.FullDiskFileSystem
import app.metime.core.fakes.LibraryFixtures
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.fakes.testDriverFactory
import app.metime.core.navigation.Area
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Phase 9 core fixes (T131–T133, T137, T138), each written to fail before its fix. */
class FollowUpSafetyTest {
    private val platform = TestPlatformServices()
    private val fs = platform.services.fileSystem
    private val cores = mutableListOf<AppCore>()

    @AfterTest
    fun tearDown() = cores.forEach { it.close() }

    private fun core(services: TestPlatformServices = platform) = AppCore(services.services).also { cores += it }

    private suspend fun createLibrary(items: Int) {
        val c = core()
        assertIs<StartupState.Ready>(c.start())
        LibraryFixtures.populate(c, platform.clock, items)
        c.close()
    }

    private fun damageMiddle() {
        val db = platform.locations.libraryDb
        val pages = (fs.metadata(db).size!! / 4096).toInt()
        LibraryFixtures.damagePages(fs, db, fromPage = pages / 2, toPage = pages / 2 + 3)
    }

    // T131 ---------------------------------------------------------------------------------------

    // T132 ---------------------------------------------------------------------------------------

    @Test
    fun aFullDiskDuringRepairIsAHandledState() =
        runTest {
            createLibrary(items = 50)
            damageMiddle()
            val before = fs.read(platform.locations.libraryDb) { readByteString() }
            val full =
                TestPlatformServices(
                    root = platform.root,
                    fileSystem = FullDiskFileSystem(fs, failInside = "/cache/work/"),
                )

            val state = core(full).start()

            assertIs<StartupState.RepairNeedsSpace>(state)
            // The damaged library is intact somewhere: still in place, or byte for byte in quarantine.
            val copies =
                listOf(platform.locations.libraryDb) +
                    fs.list(platform.locations.quarantineDir).filter { it.name.endsWith(".db") }
            assertTrue(copies.any { fs.exists(it) && fs.read(it) { readByteString() } == before })
        }

    @Test
    fun notEnoughFreeSpaceForARepairIsAHandledState() =
        runTest {
            createLibrary(items = 50)
            damageMiddle()
            val tight = TestPlatformServices(root = platform.root)
            tight.freeSpace.bytes = 1024

            assertIs<StartupState.RepairNeedsSpace>(core(tight).start())
            assertTrue(fs.exists(platform.locations.libraryDb), "nothing moved when there isn't room to repair")

            // T108 review: meanwhile the Share Extension doesn't write into the damaged library.
            val before = fs.read(platform.locations.libraryDb) { readByteString() }
            val share =
                app.metime.core.capture
                    .CaptureCore(platform.services)
            try {
                assertEquals(
                    app.metime.core.capture.CaptureOutcome.Queued,
                    share.capture(
                        app.metime.core.capture
                            .SharePayload(text = "https://example.com/a"),
                    ),
                )
                share.closeAndWait()
            } finally {
                share.close()
            }
            assertEquals(before, fs.read(platform.locations.libraryDb) { readByteString() }, "untouched")
            assertEquals(1, fs.list(platform.locations.inboxDir).count { it.name.endsWith(".json") }, "waiting")

            // Once there's room, the repair runs and the share is applied.
            assertTrue(core(TestPlatformServices(root = platform.root)).start() !is StartupState.RepairNeedsSpace)
            assertTrue(!fs.exists(platform.locations.needsRepairMarker), "the marker goes once the library opens")
        }

    @Test
    fun aRepairThatKeepsFailingFallsBackToAFreshLibrary() =
        runTest {
            createLibrary(items = 50)
            LibraryFixtures.damageDataPages(fs, platform.locations.libraryDb)
            val failing = {
                TestPlatformServices(
                    root = platform.root,
                    drivers =
                        FaultyDriverFactory(testDriverFactory(), pathMarker = "staging", failWrite = { sql, _ ->
                            sql.contains("content_item")
                        }),
                )
            }
            repeat(RepairMarker.MAX_ATTEMPTS) { assertFailsWith<IllegalStateException> { core(failing()).start() } }

            val state = assertIs<StartupState.LibraryRecovered>(core(failing()).start())
            assertTrue(state.report.nothingRecovered)
            assertTrue(
                fs.list(platform.locations.quarantineDir).any { it.name.endsWith(".db") },
                "the damaged copy is kept",
            )
        }

    // T133 ---------------------------------------------------------------------------------------

    @Test
    fun aTableThatCantBeReadIsReportedAsIncomplete() =
        runTest {
            val other = TestPlatformServices()
            val source = core(other)
            assertIs<StartupState.Ready>(source.start())
            LibraryFixtures.populate(source, other.clock, items = 30)
            source.close()
            val sourceDb = platform.root / "source.db"
            fs.createDirectories(platform.root)
            fs.copy(other.locations.libraryDb, sourceDb)

            val drivers =
                FaultyDriverFactory(testDriverFactory(), pathMarker = "repair-", corruptQuery = { sql, _ ->
                    sql.contains("note") && !sql.contains("content_item") && !sql.contains("sqlite_master")
                })
            val target = core(TestPlatformServices())
            assertIs<StartupState.Ready>(target.start())
            val report =
                LibraryRepairer(TestPlatformServices(root = platform.root, drivers = drivers).services)
                    .repair(sourceDb, target.connection) { }

            assertEquals(30, report.recovered.items)
            assertTrue(RecoveredKind.NOTES in report.incomplete, "notes are flagged as lost in unknown numbers")
            assertFalse(RecoveredKind.ITEMS in report.incomplete)
        }

    // T137 ---------------------------------------------------------------------------------------

    @Test
    fun shutdownWaitsForQueuedLibraryWork() =
        runTest {
            val c = core()
            assertIs<StartupState.Ready>(c.start())
            // Started at once, so the write is already queued on the library thread when shutdown begins.
            val write = async(start = CoroutineStart.UNDISPATCHED) { c.navigation.recordArea(Area.PLAYLISTS) }
            c.shutdown()
            write.await()
            assertFalse(c.isLibraryOpen)
        }

    // T138 ---------------------------------------------------------------------------------------

    @Test
    fun theRepairMarkerLivesInTheExcludedQuarantineFolder() {
        RepairMarker(platform.services).write(RepairMarker.Pending("library-1.db", platform.clock.now(), attempts = 0))
        assertTrue(fs.exists(platform.locations.quarantineDir / "repair-pending"))
        assertFalse(fs.exists(platform.root / "repair-pending"))
    }

    @Test
    fun aFailingBackupExclusionNeverBlocksStartup() =
        runTest {
            val failing =
                TestPlatformServices(root = platform.root).let { base ->
                    object {
                        val services =
                            app.metime.core.platform.PlatformServices(
                                fileSystem = base.services.fileSystem,
                                locations = base.services.locations,
                                clock = base.services.clock,
                                freeSpace = base.services.freeSpace,
                                appInfo = base.services.appInfo,
                                databaseDrivers = base.services.databaseDrivers,
                                imagePixels = base.services.imagePixels,
                                diagnostics = base.services.diagnostics,
                                backupExclusion = { error("setResourceValue failed") },
                            )
                    }
                }
            val c = AppCore(failing.services).also { cores += it }
            assertIs<StartupState.Ready>(c.start())
        }
}
