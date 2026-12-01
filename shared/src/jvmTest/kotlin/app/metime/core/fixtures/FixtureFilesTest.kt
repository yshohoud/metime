package app.metime.core.fixtures

import app.metime.core.library.LibraryConnection
import app.metime.core.platform.JvmDatabaseDriverFactory
import okio.Path.Companion.toPath
import kotlin.test.Test
import kotlin.test.assertEquals

/** T116: committed upgrade fixtures keep the schema version their name says. */
class FixtureFilesTest {
    @Test
    fun v1FixtureIsReallyVersionOne() {
        val driver = JvmDatabaseDriverFactory().open("src/commonTest/resources/fixtures/library-v1.db".toPath())
        try {
            assertEquals(1L, LibraryConnection.schemaVersion(driver))
        } finally {
            driver.close()
        }
    }

    @Test
    fun v2FixtureIsReallyVersionTwo() {
        val driver = JvmDatabaseDriverFactory().open("src/commonTest/resources/fixtures/library-v2.db".toPath())
        try {
            assertEquals(2L, LibraryConnection.schemaVersion(driver))
        } finally {
            driver.close()
        }
    }

    @Test
    fun generatorRefusesToOverwriteAnExistingFixture() {
        val existing = "src/commonTest/resources/fixtures/library-v1.db".toPath()
        val error = runCatching { FixtureMain.main(arrayOf("schema", existing.parent.toString())) }.exceptionOrNull()
        assertEquals(true, error is IllegalStateException, "expected a refusal, got $error")
    }
}
