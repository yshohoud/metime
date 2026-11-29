package app.metime.core.export

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.fakes.LibraryFixtures
import app.metime.core.fakes.TestPlatformServices
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** T089: a 10,000-item export is fast and streams instead of building the file in memory (SC-006). */
class ExportPerformanceTest {
    @Test
    fun tenThousandItemsExportQuicklyWithFlatMemory() =
        runTest(timeout = 5.minutes) {
            val platform = TestPlatformServices()
            val core = AppCore(platform.services)
            try {
                assertIs<StartupState.Ready>(core.start())
                LibraryFixtures.populate(core.connection, items = 10_000)
                val runtime = Runtime.getRuntime()
                System.gc()
                val baseline = runtime.totalMemory() - runtime.freeMemory()
                var peak = baseline
                var last: ExportProgress? = null
                val started = TimeSource.Monotonic.markNow()
                core.export
                    .export()
                    .onEach {
                        last = it
                        peak = maxOf(peak, runtime.totalMemory() - runtime.freeMemory())
                    }.collect()
                val took = started.elapsedNow()
                assertIs<ExportProgress.Completed>(last)
                // SC-006 asks for 30 seconds on a phone; CI machines get the same budget.
                assertTrue(took < 30.seconds, "export took $took")
                val growth = peak - baseline
                assertTrue(growth < MAX_HEAP_GROWTH, "heap grew by ${growth / 1_048_576} MB")
            } finally {
                core.close()
            }
        }

    private companion object {
        /** The 10,000-item file is about 8 MB; holding it (or the rows) in memory would exceed this. */
        const val MAX_HEAP_GROWTH = 96L * 1_048_576
    }
}
