package app.metime.core.export

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.fakes.LibraryFixtures
import app.metime.core.fakes.TestPlatformServices
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** T088: an interrupted export never looks complete, and leftovers are cleaned up (FR-021). */
class ExportAtomicityTest {
    private val platform = TestPlatformServices()
    private val fs = platform.services.fileSystem
    private val exports = platform.locations.exportsTmpDir
    private val cores = mutableListOf<AppCore>()

    @AfterTest
    fun tearDown() = cores.forEach { it.close() }

    private suspend fun started(items: Int = 0): AppCore =
        AppCore(platform.services).also {
            cores += it
            assertIs<StartupState.Ready>(it.start())
            if (items > 0) LibraryFixtures.populate(it, platform.clock, items, longTitles = false)
        }

    private fun files() = if (fs.exists(exports)) fs.list(exports).map { it.name } else emptyList()

    @Test
    fun cancellingMidwayLeavesNothingBehind() =
        runTest {
            val core = started()
            // A bulk fixture: enough items that the export reports progress before it ends, too many
            // to save one by one through the app in a unit test.
            LibraryFixtures.populate(core.connection, items = 2_000, longTitles = false)
            // first() stops collecting after the first progress update, which cancels the export.
            assertIs<ExportProgress.Writing>(core.export.export().first())
            assertEquals(emptyList(), files())
        }

    @Test
    fun completedComesOnlyAfterTheFileIsInPlace() =
        runTest {
            val core = started(items = 50)
            val updates = core.export.export().toList()
            val done = assertIs<ExportProgress.Completed>(updates.last())
            assertTrue(updates.dropLast(1).none { it is ExportProgress.Completed })
            assertTrue(fs.exists(done.path.toPath()))
            assertTrue(
                done.path
                    .toPath()
                    .name
                    .matches(Regex("""MeTime-Export-\d{4}-\d{2}-\d{2}\.json""")),
            )
            assertFalse(files().any { it.endsWith(".tmp") }, "temporary file renamed: ${files()}")
            assertEquals(50, done.itemCount)
        }

    @Test
    fun aLeftoverTemporaryFileIsRemovedAtStartup() =
        runTest {
            fs.createDirectories(exports)
            fs.write(exports / "MeTime-Export-2026-01-01.json.tmp") { writeUtf8("{\"items\":[") }
            started()
            assertEquals(emptyList(), files())
        }

    @Test
    fun notEnoughSpaceIsReported() =
        runTest {
            val core = started(items = 20)
            platform.freeSpace.bytes = 1_000
            val result = core.export.export().last()
            assertEquals(ExportProgress.Failed(ExportFailure.NOT_ENOUGH_SPACE), result)
            assertEquals(emptyList(), files())
        }
}
