package app.metime.android.benchmark

import android.app.Activity
import android.os.Bundle
import android.util.Log
import app.metime.android.MeTimeApplication
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.IOException

/**
 * Benchmark build only (T103): replaces the library with the 10,000-item sample, so the startup
 * benchmark measures a realistic library (SC-001). Never in release builds.
 */
class BenchmarkSetupActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as MeTimeApplication
        val failure =
            runBlocking {
                app
                    .restartCore {
                        val target = File(filesDir, "metime/library.db")
                        target.parentFile?.mkdirs()
                        listOf("", "-wal", "-shm").forEach { File(target.path + it).delete() }
                        assets.open("sample-library-10k.db").use { input ->
                            target.outputStream().use { input.copyTo(it) }
                        }
                    }.await()
            }
        if (failure != null) Log.w("MeTime", "Benchmark setup failed: ${failure::class.simpleName}")
        if (failure is IOException) setResult(RESULT_CANCELED) else setResult(RESULT_OK)
        finish()
    }
}
