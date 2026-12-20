package app.metime.benchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * T103, SC-001: cold and warm start with the 10,000-item sample library. Targets on a recent
 * phone: ready in 2 s cold and 1 s warm, without the 1 s the splash screen stays after a cold start
 * (SplashHold): take that off the cold result. Run with
 * `./gradlew :benchmark:connectedBenchmarkAndroidTest` on a real device for meaningful numbers.
 */
@RunWith(AndroidJUnit4::class)
class StartupBenchmark {
    @get:Rule
    val rule = MacrobenchmarkRule()

    @Test
    fun coldStart() = startup(StartupMode.COLD)

    @Test
    fun warmStart() = startup(StartupMode.WARM)

    private fun startup(mode: StartupMode) =
        rule.measureRepeated(
            packageName = SampleLibrary.PACKAGE,
            metrics = listOf(StartupTimingMetric()),
            compilationMode = CompilationMode.Partial(),
            startupMode = mode,
            iterations = ITERATIONS,
            setupBlock = { SampleLibrary.loadOnce(this) },
        ) {
            startActivityAndWait()
            // Ready means the main navigation is on screen, not just the first frame.
            device.wait(Until.hasObject(By.text("Library")), READY_TIMEOUT_MS)
        }

    private companion object {
        const val ITERATIONS = 5
        const val READY_TIMEOUT_MS = 10_000L
    }
}
