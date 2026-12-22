package app.metime.core.library

import app.metime.core.AppCore
import app.metime.core.RecoveryReport
import app.metime.core.StartupState
import app.metime.core.TableCounts
import app.metime.core.fakes.FaultyDriverFactory
import app.metime.core.fakes.FullDiskFileSystem
import app.metime.core.fakes.LibraryFixtures
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.fakes.TestSchemaV2
import app.metime.core.fakes.testDriverFactory
import kotlinx.coroutines.test.runTest
import okio.ByteString
import okio.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

/** Phase 8 data-safety fixes (T109–T117), each written to fail before its fix. */
class DataSafetyTest {
    private val platform = TestPlatformServices()
    private val fs = platform.services.fileSystem
    private val cores = mutableListOf<AppCore>()

    @AfterTest
    fun tearDown() = cores.forEach { it.close() }

    private fun core(
        services: TestPlatformServices = platform,
        schema: LibrarySchema = DefaultLibrarySchema,
    ) = AppCore(services.services, schema).also { cores += it }

    private suspend fun createLibrary(
        items: Int,
        schema: LibrarySchema = DefaultLibrarySchema,
    ) {
        val c = core(schema = schema)
        assertIs<StartupState.Ready>(c.start())
        LibraryFixtures.populate(c, platform.clock, items)
        c.close()
    }

    private fun damageMiddle() {
        val db = platform.locations.libraryDb
        val pages = (fs.metadata(db).size!! / 4096).toInt()
        LibraryFixtures.damagePages(fs, db, fromPage = pages / 2, toPage = pages / 2 + 3)
    }

    private fun hash(path: Path): ByteString = fs.read(path) { readByteString() }.sha256()

    // T109 ---------------------------------------------------------------------------------------

    @Test
    fun interruptedRepairResumesOnTheNextLaunch() =
        runTest {
            createLibrary(items = 300)
            damageMiddle()
            val failing =
                TestPlatformServices(
                    root = platform.root,
                    clock = platform.clock,
                    drivers =
                        FaultyDriverFactory(testDriverFactory(), pathMarker = "staging", failWrite = { sql, n ->
                            sql.contains("content_item") && n > 50
                        }),
                )

            assertFailsWith<IllegalStateException> { core(failing).start() }
            // The half-built library never became the live one.
            assertFalse(fs.exists(platform.locations.libraryDb), "a partial repair must not be opened as the library")

            val resumed = core()
            val report = assertIs<StartupState.LibraryRecovered>(resumed.start()).report
            val reference = referenceRepair()
            assertEquals(reference.recovered, report.recovered)
            assertEquals(report.recovered.items, resumed.libraryCounts().items)
            assertTrue(report.recovered.items > 0)
        }

    /** Repairs a copy of the quarantined library in a separate root, to know the expected counts. */
    private suspend fun referenceRepair(): RecoveryReport {
        val quarantined = fs.list(platform.locations.quarantineDir).single { it.name.endsWith(".db") }
        val other = TestPlatformServices()
        fs.createDirectories(other.locations.root)
        fs.copy(quarantined, other.root / "source.db")
        val target = core(other)
        assertIs<StartupState.Ready>(target.start())
        return LibraryRepairer(other.services).repair(other.root / "source.db", target.connection) { }
    }

    // T110 ---------------------------------------------------------------------------------------

    @Test
    fun damageNearTheLastRowsStillRecoversTheRest() =
        runTest {
            val source = sourceLibrary(items = 300)
            // max(rowid) and every range touching rowids above 280 report corruption, as when the
            // right-most leaf page is damaged. The table's indexes are intact.
            val drivers =
                FaultyDriverFactory(testDriverFactory(), pathMarker = "repair-", corruptQuery = { sql, longs ->
                    sql.contains("FROM content_item") &&
                        !sql.contains("INDEXED BY") &&
                        (sql.contains("max(rowid)") || (longs[1] ?: 0) > 280)
                })
            val report = repairWith(drivers, source)
            assertEquals(280, report.recovered.items)
            assertEquals(20, report.skipped.items, "only rows that really existed are counted")
        }

    @Test
    fun gapsInDamagedRangesAreNotCountedAsLostRows() =
        runTest {
            val source = sourceLibrary(items = 300, deleteEvery = 3)
            val drivers =
                FaultyDriverFactory(testDriverFactory(), pathMarker = "repair-", corruptQuery = { sql, longs ->
                    val low = longs[0] ?: 0
                    val high = longs[1] ?: 0
                    sql.contains("FROM content_item WHERE rowid BETWEEN") &&
                        !sql.contains("INDEXED BY") &&
                        high >= 101 &&
                        low <= 200
                })
            val report = repairWith(drivers, source)
            val existing = 200
            assertEquals(existing, report.recovered.items + report.skipped.items)
        }

    // T117 ---------------------------------------------------------------------------------------

    @Test
    fun budgetTimeoutCountsEveryUnreadRowAsSkipped() =
        runTest {
            val source = sourceLibrary(items = 300)
            platform.clock.autoAdvance = 3_000.milliseconds
            val drivers =
                FaultyDriverFactory(testDriverFactory(), pathMarker = "repair-", corruptQuery = { sql, longs ->
                    sql.contains("FROM content_item WHERE rowid BETWEEN") &&
                        !sql.contains("INDEXED BY") &&
                        (longs[0] ?: 0) <= 150 &&
                        (longs[1] ?: 0) >= 150
                })
            val report = repairWith(drivers, source)
            assertTrue(report.timedOut)
            assertEquals(300, report.recovered.items + report.skipped.items)
            assertEquals(300, report.recovered.notes + report.skipped.notes)
        }

    // T112 ---------------------------------------------------------------------------------------

    @Test
    fun damagedLibraryFromANewerVersionIsLeftUntouched() =
        runTest {
            createLibrary(items = 50, schema = TestSchemaV2())
            LibraryFixtures.damageDataPages(fs, platform.locations.libraryDb)
            val before = hash(platform.locations.libraryDb)

            val failed = assertIs<StartupState.MigrationFailed>(core().start())
            assertEquals(DefaultLibrarySchema.version + 1, failed.fromVersion.toLong())
            assertEquals(DefaultLibrarySchema.version, failed.toVersion.toLong())
            assertEquals(before, hash(platform.locations.libraryDb))
        }

    // T113 and T115 ------------------------------------------------------------------------------

    @Test
    fun rowsTheSchemaWouldRejectAreSkippedNotFatal() =
        runTest {
            val source = rawSource(includeEnrichmentStatus = true)
            insertRawItem(source, title = "\u0000hidden", url = "https://example.com/a")
            insertRawItem(source, title = "Fine", url = "https://example.com/b")
            val report = repairWith(testDriverFactory(), source)
            assertEquals(1, report.recovered.items)
            assertEquals(1, report.skipped.items)
        }

    @Test
    fun repairReadsWhateverColumnsTheDamagedFileHas() =
        runTest {
            val source = rawSource(includeEnrichmentStatus = false)
            insertRawItem(source, title = "Old", url = "https://example.com/old", enrichment = false)
            val report = repairWith(testDriverFactory(), source)
            assertEquals(1, report.recovered.items)
        }

    // T111 ---------------------------------------------------------------------------------------

    @Test
    fun runningOutOfSpaceDuringAnUpgradeLeavesTheLibraryIntact() =
        runTest {
            createLibrary(items = 20)
            val full =
                TestPlatformServices(
                    root = platform.root,
                    fileSystem = FullDiskFileSystem(fs, failInside = "/backups/"),
                )

            val state = core(full, TestSchemaV2()).start()

            assertIs<StartupState.MigrationFailed>(state)
            assertFalse(
                fs.exists(platform.locations.backupsDir / "library-backup-v${DefaultLibrarySchema.version}.db"),
                "no partial backup is left",
            )
            val check = core()
            assertIs<StartupState.Ready>(check.start())
            assertEquals(20, check.libraryCounts().items)
        }

    // T114 ---------------------------------------------------------------------------------------

    @Test
    fun tableRebuildMigrationKeepsChildRows() =
        runTest {
            createLibrary(items = 30)
            val migrated = core(schema = TestSchemaV2(rebuildContentItem = true))
            assertIs<StartupState.Ready>(migrated.start())
            val counts = migrated.libraryCounts()
            assertEquals(30, counts.notes)
            assertEquals(30, counts.engagementEvents)
            assertEquals(30, counts.playlistEntries)
        }

    // Low findings in the same files (CLEANUP.md) -------------------------------------------------

    @Test
    fun quarantineNamesNeverCollide() {
        val manager = QuarantineManager(platform.services)
        repeat(2) {
            val db = platform.root / "victim.db"
            fs.write(db) { writeUtf8("copy $it") }
            manager.quarantine(db)
        }
        assertEquals(2, fs.list(platform.locations.quarantineDir).count { it.name.endsWith(".db") })
    }

    @Test
    fun straySidecarsAreMovedAsideBeforeANewLibraryIsCreated() =
        runTest {
            fs.createDirectories(platform.locations.root)
            val wal = platform.root / "library.db-wal"
            fs.write(wal) { writeUtf8("orphaned log") }
            assertIs<StartupState.Ready>(core().start())
            assertTrue(fs.list(platform.locations.quarantineDir).any { it.name.endsWith("-wal") })
        }

    @Test
    fun missingSchemaRecordWithExistingTablesIsTreatedAsDamaged() =
        runTest {
            createLibrary(items = 5)
            // Damage no version of the app writes: the schema record is lost while the tables remain.
            val driver = platform.drivers.open(platform.locations.libraryDb)
            driver.execute(null, "DELETE FROM library_meta", 0)
            driver.close()
            val state = core().start()
            assertIs<StartupState.LibraryRecovered>(state)
        }

    @Test
    fun onlySettingsSurvivingStillCountsAsStartedFresh() {
        val report =
            RecoveryReport(platform.clock.now(), TableCounts(settings = 2), TableCounts(items = 4), timedOut = false)
        assertTrue(report.nothingRecovered)
    }

    @Test
    fun leftoverWorkingCopiesAreClearedAtStartup() =
        runTest {
            fs.createDirectories(platform.locations.workDir)
            fs.write(platform.locations.workDir / "repair-1.db") { writeUtf8("stale") }
            assertIs<StartupState.Ready>(core().start())
            val work = platform.locations.workDir
            assertTrue(!fs.exists(work) || fs.list(work).isEmpty())
        }

    // Helpers ------------------------------------------------------------------------------------

    private suspend fun sourceLibrary(
        items: Int,
        deleteEvery: Int = 0,
    ): Path {
        val other = TestPlatformServices()
        val c = core(other)
        assertIs<StartupState.Ready>(c.start())
        LibraryFixtures.populate(c, other.clock, items)
        if (deleteEvery > 0) {
            // The source is a damaged file's stand-in: rows missing from the middle of the table leave
            // gaps in the rowids the repairer reads in ranges. Today's app never removes rows that way.
            c.connection.driver.execute(null, "DELETE FROM content_item WHERE rowid % $deleteEvery = 0", 0)
        }
        c.close()
        val source = platform.root / "source.db"
        fs.createDirectories(platform.root)
        fs.copy(other.locations.libraryDb, source)
        return source
    }

    private suspend fun repairWith(
        drivers: app.metime.core.platform.DatabaseDriverFactory,
        source: Path,
    ): RecoveryReport {
        val services = TestPlatformServices(root = platform.root, clock = platform.clock, drivers = drivers)
        val target = TestPlatformServices()
        val c = core(target)
        assertIs<StartupState.Ready>(c.start())
        val report = LibraryRepairer(services.services).repair(source, c.connection) { }
        assertNotNull(report)
        return report
    }

    /**
     * A damaged library's stand-in, written directly: older versions' tables (without newer columns)
     * holding rows today's app can't write, such as a title with a control character.
     */
    private fun rawSource(includeEnrichmentStatus: Boolean): Path {
        val source = platform.root / "raw.db"
        fs.createDirectories(platform.root)
        val driver = platform.drivers.open(source)
        val enrichment = if (includeEnrichmentStatus) "enrichment_status TEXT, " else ""
        driver.execute(
            null,
            "CREATE TABLE content_item (id TEXT, kind TEXT, source TEXT, url TEXT, local_ref TEXT, title TEXT, " +
                "thumbnail_url TEXT, duration_seconds INTEGER, state TEXT, progress_seconds INTEGER, " +
                "availability TEXT, ${enrichment}metadata TEXT, saved_at INTEGER, created_at INTEGER, " +
                "updated_at INTEGER)",
            0,
        )
        driver.close()
        return source
    }

    private fun insertRawItem(
        source: Path,
        title: String,
        url: String,
        enrichment: Boolean = true,
    ) {
        val driver = platform.drivers.open(source)
        val (columns, values) =
            if (enrichment) {
                ", enrichment_status" to ", 'done'"
            } else {
                "" to ""
            }
        driver.execute(
            null,
            "INSERT INTO content_item (id, kind, source, url, title, state, progress_seconds, availability$columns, " +
                "metadata, saved_at, created_at, updated_at) VALUES (?, 'video', 'web', ?, ?, 'unplayed', 0, " +
                "'available'$values, '{}', 1, 1, 1)",
            3,
        ) {
            bindString(0, LibraryFixtures.randomId())
            bindString(1, url)
            bindString(2, title)
        }
        driver.close()
    }
}
