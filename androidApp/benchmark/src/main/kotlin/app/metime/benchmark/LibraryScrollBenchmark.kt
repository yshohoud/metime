package app.metime.benchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.TraceSectionMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * T032, SC-001 and SC-002: opening the Library with the 10,000-item sample (with its bundled
 * pictures) and flinging through it. Targets on the reference devices: first cards within 1 s
 * (`LibraryFirstPageMs`), no more than 1 % of frames dropped (`frameOverrunMs` above 0 in under 1 %
 * of frames). Run with `./gradlew :benchmark:connectedBenchmarkAndroidTest` on a real device.
 */
@RunWith(AndroidJUnit4::class)
class LibraryScrollBenchmark {
    @get:Rule
    val rule = MacrobenchmarkRule()

    @OptIn(ExperimentalMetricApi::class)
    @Test
    fun openAndScrollTheSampleLibrary() =
        rule.measureRepeated(
            packageName = SampleLibrary.PACKAGE,
            metrics = listOf(FrameTimingMetric(), TraceSectionMetric(FIRST_PAGE, TraceSectionMetric.Mode.First)),
            compilationMode = CompilationMode.Partial(),
            startupMode = StartupMode.COLD,
            iterations = ITERATIONS,
            setupBlock = { SampleLibrary.loadOnce(this) },
        ) {
            startActivityAndWait()
            device.wait(Until.hasObject(By.scrollable(true)), READY_TIMEOUT_MS)
            val feed = device.findObject(By.scrollable(true))
            // Flings start away from the edges, so they don't trigger system gestures.
            feed.setGestureMargin(device.displayWidth / EDGE_FRACTION)
            repeat(FLINGS_DOWN) { feed.fling(Direction.DOWN) }
            repeat(FLINGS_UP) { feed.fling(Direction.UP) }
        }

    private companion object {
        /** LibraryScreen.kt FIRST_PAGE_TRACE. */
        const val FIRST_PAGE = "LibraryFirstPage"
        const val ITERATIONS = 3
        const val READY_TIMEOUT_MS = 10_000L
        const val EDGE_FRACTION = 5
        const val FLINGS_DOWN = 12
        const val FLINGS_UP = 4
    }
}
