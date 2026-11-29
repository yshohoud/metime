package app.metime.benchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.MacrobenchmarkScope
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
 * phone: ready in 2 s cold and 1 s warm. Run with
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
            packageName = PACKAGE,
            metrics = listOf(StartupTimingMetric()),
            compilationMode = CompilationMode.Partial(),
            startupMode = mode,
            iterations = ITERATIONS,
            setupBlock = { loadSampleLibraryOnce() },
        ) {
            startActivityAndWait()
            // Ready means the main navigation is on screen, not just the first frame.
            device.wait(Until.hasObject(By.text("Library")), READY_TIMEOUT_MS)
        }

    private fun MacrobenchmarkScope.loadSampleLibraryOnce() {
        if (loaded) return
        // The setup screen draws nothing and finishes once the library is in place; `am start -W`
        // returns when it has.
        device.executeShellCommand("am start -W -n $PACKAGE/$PACKAGE_CODE.benchmark.BenchmarkSetupActivity")
        killProcess()
        loaded = true
    }

    private companion object {
        const val PACKAGE = "com.shohoud.metime"
        const val PACKAGE_CODE = "app.metime.android"
        const val ITERATIONS = 5
        const val READY_TIMEOUT_MS = 10_000L
        var loaded = false
    }
}
