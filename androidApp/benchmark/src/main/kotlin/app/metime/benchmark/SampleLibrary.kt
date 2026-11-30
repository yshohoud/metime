package app.metime.benchmark

import androidx.benchmark.macro.MacrobenchmarkScope

/** Puts the 10,000-item sample library in place once per run (benchmark build only). */
object SampleLibrary {
    const val PACKAGE = "com.shohoud.metime"
    private const val PACKAGE_CODE = "app.metime.android"
    private var loaded = false

    fun loadOnce(scope: MacrobenchmarkScope) {
        if (loaded) return
        // The setup screen draws nothing and finishes once the library is in place; `am start -W`
        // returns when it has.
        scope.device.executeShellCommand("am start -W -n $PACKAGE/$PACKAGE_CODE.benchmark.BenchmarkSetupActivity")
        scope.killProcess()
        loaded = true
    }
}
