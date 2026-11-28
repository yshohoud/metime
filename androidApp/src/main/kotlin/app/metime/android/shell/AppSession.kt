package app.metime.android.shell

import app.metime.core.AppCore
import app.metime.core.StartupProgress
import app.metime.core.StartupState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/** One running [AppCore]: starts it off the main thread and exposes the result to the UI (T041). */
class AppSession(
    val core: AppCore,
    private val scope: CoroutineScope,
    simulatedStartup: StartupState?,
    simulatedProgress: StartupProgress?,
) {
    /** Library writes and the reads that depend on them run in order on one background thread. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val libraryDispatcher = Dispatchers.IO.limitedParallelism(1)

    private val startupState = MutableStateFlow<StartupState?>(null)

    /** Null until startup finishes. */
    val startup: StateFlow<StartupState?> = startupState.asStateFlow()

    /** Non-null while the library is being repaired. */
    val progress: StateFlow<StartupProgress?> =
        if (simulatedProgress != null) MutableStateFlow(simulatedProgress) else core.startupProgress

    private val startJob: Job =
        scope.launch(libraryDispatcher) {
            val real = core.start()
            if (simulatedProgress == null) startupState.value = simulatedStartup ?: real
        }

    /** Runs [block] on the library thread, after startup. */
    fun launch(block: suspend AppCore.() -> Unit): Job =
        scope.launch(libraryDispatcher) {
            startJob.join()
            if (core.isLibraryOpen) core.block()
        }

    /** Waits for startup to finish so the database is never closed mid-open. */
    fun close() {
        runBlocking { startJob.join() }
        core.close()
    }
}
