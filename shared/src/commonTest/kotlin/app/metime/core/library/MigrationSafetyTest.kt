package app.metime.core.library

import app.cash.sqldelight.db.SqlDriver
import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.fakes.LibraryFixtures
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.fakes.feedItems
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** T016: backup before migrating, rollback on failure, backup removed after the next good launch (research.md R4). */
class MigrationSafetyTest {
    private val platform = TestPlatformServices()
    private val fs = platform.services.fileSystem
    private val cores = mutableListOf<AppCore>()

    @AfterTest
    fun tearDown() = cores.forEach { it.close() }

    private fun core(schema: LibrarySchema = DefaultLibrarySchema): AppCore =
        AppCore(platform.services, schema).also {
            cores +=
                it
        }

    /** The next schema version after the app's, used only by these tests (a migration writes the schema directly). */
    private class TestSchemaV2(private val fail: Boolean) : LibrarySchema {
        override val version: Long = NEXT

        override fun create(driver: SqlDriver) {
            DefaultLibrarySchema.create(driver)
            driver.execute(null, "ALTER TABLE content_item ADD COLUMN rating INTEGER", 0)
        }

        override fun migrate(
            driver: SqlDriver,
            fromVersion: Long,
            toVersion: Long,
        ) {
            driver.execute(null, "ALTER TABLE content_item ADD COLUMN rating INTEGER", 0)
            if (fail) error("simulated migration failure")
        }
    }

    private suspend fun createV1Library(items: Int) {
        val v1 = core()
        assertIs<StartupState.Ready>(v1.start())
        LibraryFixtures.populate(v1, platform.clock, items)
        v1.close()
    }

    private fun backup() = platform.locations.backupsDir / "library-backup-v$CURRENT.db"

    @Test
    fun failedMigrationRollsBackAndKeepsBackup() =
        runTest {
            createV1Library(items = 20)

            val state = core(TestSchemaV2(fail = true)).start()

            val failed = assertIs<StartupState.MigrationFailed>(state)
            assertEquals(CURRENT, failed.fromVersion.toLong())
            assertEquals(NEXT, failed.toVersion.toLong())
            assertTrue(fs.exists(backup()), "backup must be kept after a failed migration")

            // Previous data is intact and still at the app's version.
            val check = core()
            assertIs<StartupState.Ready>(check.start())
            assertEquals(20, check.libraryCounts().items)
            assertEquals(20, check.feedItems().size)
            // The stored schema version has no app-visible equivalent: this is a migration test.
            assertEquals(CURRENT, LibraryConnection.schemaVersion(check.connection.driver))
        }

    @Test
    fun successfulMigrationKeepsBackupUntilNextLaunch() =
        runTest {
            createV1Library(items = 5)

            val migrating = core(TestSchemaV2(fail = false))
            assertIs<StartupState.Ready>(migrating.start())
            // The stored schema version has no app-visible equivalent: this is a migration test.
            assertEquals(NEXT, LibraryConnection.schemaVersion(migrating.connection.driver))
            assertTrue(fs.exists(backup()), "backup is taken before migrating")
            migrating.close()

            val next = core(TestSchemaV2(fail = false))
            assertIs<StartupState.Ready>(next.start())
            assertFalse(fs.exists(backup()), "backup is deleted after the next successful launch")
            assertEquals(5, next.libraryCounts().items)
            assertEquals(5, next.feedItems().size)
        }

    @Test
    fun newerLibraryThanAppIsNeverTouched() =
        runTest {
            createV1Library(items = 3)
            val newer = core(TestSchemaV2(fail = false))
            assertIs<StartupState.Ready>(newer.start())
            newer.close()

            val older = core(DefaultLibrarySchema)
            val failed = assertIs<StartupState.MigrationFailed>(older.start())
            assertEquals(NEXT, failed.fromVersion.toLong())
            assertEquals(CURRENT, failed.toVersion.toLong())
        }

    private companion object {
        /** The app's schema version ("v1" in these tests' names) and the test-only next one. */
        val CURRENT = DefaultLibrarySchema.version
        val NEXT = CURRENT + 1
    }
}
