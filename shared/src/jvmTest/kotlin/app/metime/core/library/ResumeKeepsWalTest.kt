package app.metime.core.library

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.fakes.LibraryFixtures
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.library.model.toRow
import kotlinx.coroutines.runBlocking
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * T131: a crash moved library.db into quarantine but left its -wal behind. The WAL's rows must
 * survive. JVM-only: it needs one plain JDBC connection held open so SQLite keeps the WAL.
 */
class ResumeKeepsWalTest {
    @Test
    fun resumeAfterAHalfFinishedQuarantineKeepsTheWal() =
        runBlocking {
            val platform = TestPlatformServices()
            val fs = platform.services.fileSystem
            val setup = AppCore(platform.services)
            assertIs<StartupState.Ready>(setup.start())
            LibraryFixtures.populate(setup.connection, items = 10)
            setup.close()

            val db = platform.locations.libraryDb
            val wal = platform.root / "library.db-wal"
            // An open connection keeps SQLite from checkpointing the WAL into the main file.
            val holder = DriverManager.getConnection("jdbc:sqlite:$db")
            holder.createStatement().use { it.executeQuery("SELECT count(*) FROM content_item").close() }
            val writer = AppCore(platform.services)
            assertIs<StartupState.Ready>(writer.start())
            (11..15).forEach {
                writer.connection.database.contentItemQueries
                    .insert(LibraryFixtures.item(it).toRow())
            }
            assertTrue(fs.exists(wal) && fs.metadata(wal).size!! > 0, "the WAL holds uncheckpointed rows")

            // The crash: library.db is already in quarantine, its -wal is still beside the library.
            val target = QuarantineManager(platform.services).reserve()
            fs.copy(db, target.path)
            val savedWal = platform.root / "saved-wal"
            fs.copy(wal, savedWal)
            writer.close()
            holder.close()
            fs.delete(db)
            fs.delete(wal, mustExist = false)
            fs.delete(platform.root / "library.db-shm", mustExist = false)
            fs.atomicMove(savedWal, wal)
            RepairMarker(platform.services).write(RepairMarker.Pending(target.path.name, target.at, attempts = 0))

            val resumed = AppCore(platform.services)
            val report = assertIs<StartupState.LibraryRecovered>(resumed.start()).report

            assertEquals(15, report.recovered.items, "rows that were only in the WAL are recovered")
            assertTrue(fs.list(platform.locations.quarantineDir).any { it.name.endsWith(".db-wal") }, "the WAL is kept")
            resumed.close()
        }
}
