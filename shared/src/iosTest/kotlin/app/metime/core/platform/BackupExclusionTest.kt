package app.metime.core.platform

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.fakes.newTestRoot
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.test.runTest
import platform.Foundation.NSNumber
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** T128, invariant 19: the library moves with the phone; caches and copies don't. */
@OptIn(ExperimentalForeignApi::class)
class BackupExclusionTest {
    private fun excluded(path: String): Boolean? {
        val url = NSURL.fileURLWithPath(path)
        val values = url.resourceValuesForKeys(listOf(NSURLIsExcludedFromBackupKey), null)
        return (values?.get(NSURLIsExcludedFromBackupKey) as? NSNumber)?.boolValue
    }

    @Test
    fun cachesAndCopiesAreExcludedAndTheLibraryIsNot() =
        runTest {
            val root = newTestRoot()
            val core = AppCore(iosPlatformServicesAt(root, "test", "1"))
            assertIs<StartupState.Ready>(core.start())
            val locations = AppStorageLocations(root)
            listOf(
                locations.cacheDir,
                locations.quarantineDir,
                locations.backupsDir,
                locations.downloadsDir,
                locations.diagnosticsDir,
            ).forEach { dir -> assertEquals(true, excluded(dir.toString()), "$dir must be excluded from backup") }
            assertEquals(false, excluded(locations.libraryDb.toString()), "the library must be backed up")
            core.close()
        }
}
