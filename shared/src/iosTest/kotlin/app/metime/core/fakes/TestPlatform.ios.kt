package app.metime.core.fakes

import app.metime.core.platform.DatabaseDriverFactory
import app.metime.core.platform.NativeDatabaseDriverFactory
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.toKString
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import platform.Foundation.NSTemporaryDirectory
import platform.posix.getenv
import kotlin.uuid.Uuid

actual val testFileSystem: FileSystem = FileSystem.SYSTEM

actual fun newTestRoot(): Path {
    val path = NSTemporaryDirectory().toPath() / "metime-test-${Uuid.random()}"
    FileSystem.SYSTEM.createDirectories(path)
    return path
}

actual fun testDriverFactory(): DatabaseDriverFactory = NativeDatabaseDriverFactory()

/** Gradle passes the folder to the simulator (SIMCTL_CHILD_METIME_TEST_RESOURCES, shared/build.gradle.kts). */
@OptIn(ExperimentalForeignApi::class)
actual fun testResourcesDir(): Path =
    checkNotNull(getenv("METIME_TEST_RESOURCES")?.toKString()) {
        "METIME_TEST_RESOURCES isn't set; run the tests through Gradle"
    }.toPath()
