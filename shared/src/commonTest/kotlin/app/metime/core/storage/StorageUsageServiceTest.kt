package app.metime.core.storage

import app.metime.core.fakes.TestPlatformServices
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import okio.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** T072: storage usage counts every app-owned file, and only those (FR-016 Storage, research.md R12). */
class StorageUsageServiceTest {
    private val platform = TestPlatformServices()
    private val fs = platform.services.fileSystem
    private val at = platform.locations

    private fun write(
        path: Path,
        bytes: Int,
    ) {
        fs.createDirectories(path.parent!!)
        fs.write(path) { write(ByteArray(bytes)) }
    }

    private fun seed(): Long {
        write(at.libraryDb, 4_096)
        write(at.root / "library.db-wal", 1_000)
        write(at.root / "library.db-shm", 32_768)
        write(at.backupsDir / "library-v1.db", 2_048)
        write(at.quarantineDir / "library-1.db", 3_000)
        write(at.workDir / "repair.db", 500)
        write(at.exportsTmpDir / "export.zip", 700)
        write(at.diagnosticsDir / "install-id", 36)
        // Feature 002 (FR-009a): the picture cache and card colours are counted too.
        write(at.imageCacheDir / "journal", 64)
        write(at.imageCacheDir / "3f2a.1", 20_000)
        write(at.paletteCacheDir / "ab12.json", 300)
        // Feature 003: shares waiting in the inbox and pictures kept with their items.
        write(at.inboxDir / "0b8f.json", 400)
        write(at.inboxDir / "0b8f.img", 9_000)
        write(at.picturesDir / "0b8f.jpg", 80_000)
        return 4_096L + 1_000 + 32_768 + 2_048 + 3_000 + 500 + 700 + 36 + 64 + 20_000 + 300 + 400 + 9_000 + 80_000
    }

    @Test
    fun theTotalIncludesEveryAppOwnedFile() =
        runTest {
            val expected = seed()
            val totals = StorageUsageService(platform.services).usage().toList()
            assertEquals(StorageUsage(expected, isFinal = true), totals.last())
        }

    @Test
    fun runningTotalsComeBeforeTheFinalOne() =
        runTest {
            seed()
            val totals = StorageUsageService(platform.services).usage().toList()
            assertTrue(totals.size > 1, "running totals: $totals")
            assertTrue(totals.dropLast(1).none { it.isFinal })
            assertEquals(totals.map { it.totalBytes }.sorted(), totals.map { it.totalBytes }, "totals only grow")
        }

    @Test
    fun filesOutsideAppStorageAreNeverCounted() =
        runTest {
            val expected = seed()
            val outside = at.root.parent!! / "someone-else"
            write(outside / "big.bin", 1_000_000)
            assertEquals(
                expected,
                StorageUsageService(platform.services)
                    .usage()
                    .toList()
                    .last()
                    .totalBytes,
            )
        }

    @Test
    fun anEmptyInstallUsesNothing() =
        runTest {
            assertEquals(
                StorageUsage(0, isFinal = true),
                StorageUsageService(platform.services).usage().toList().last(),
            )
        }
}
