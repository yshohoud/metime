package app.metime.core.fixtures

import app.metime.core.library.DefaultLibrarySchema
import app.metime.core.library.LibraryConnection
import app.metime.core.platform.JvmDatabaseDriverFactory
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T116: committed upgrade fixtures keep the schema version their name says. Each is read from a
 * copy, so a test never opens a committed fixture read-write (a crash could leave `-wal`/`-shm`
 * files in `resources/`; CLEANUP, fixed in feature 005 T006).
 */
class FixtureFilesTest {
    private val fixtures = "src/commonTest/resources/fixtures".toPath()

    private fun copied(fixture: Path): Path {
        val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "metime-fixture-${System.nanoTime()}"
        FileSystem.SYSTEM.createDirectories(dir)
        return (dir / fixture.name).also { FileSystem.SYSTEM.copy(fixture, it) }
    }

    @Test
    fun everyFixtureIsReallyTheVersionItsNameSays() {
        val files = FileSystem.SYSTEM.list(fixtures).filter { it.name.matches(Regex("""library-v\d+\.db""")) }
        assertTrue(files.size >= 3, "fixtures for v1, v2 and v3")
        for (fixture in files) {
            val version =
                fixture.name
                    .removePrefix("library-v")
                    .removeSuffix(".db")
                    .toLong()
            val driver = JvmDatabaseDriverFactory().open(copied(fixture))
            try {
                assertEquals(version, LibraryConnection.schemaVersion(driver), fixture.name)
            } finally {
                driver.close()
            }
        }
    }

    @Test
    fun theCurrentVersionHasAFixture() {
        val current = fixtures / "library-v${DefaultLibrarySchema.version}.db"
        assertTrue(FileSystem.SYSTEM.exists(current), "run ./gradlew :shared:generateFixtures (CLAUDE.md)")
    }

    @Test
    fun generatorRefusesToOverwriteAnExistingFixture() {
        // In a scratch folder holding a copy, so a failure here never writes into resources/.
        val existing = copied(fixtures / "library-v${DefaultLibrarySchema.version}.db")
        val error = runCatching { FixtureMain.main(arrayOf("schema", existing.parent.toString())) }.exceptionOrNull()
        assertEquals(true, error is IllegalStateException, "expected a refusal, got $error")
    }
}
