package app.metime.core.fakes

import app.metime.core.platform.DatabaseDriverFactory
import app.metime.core.platform.NativeDatabaseDriverFactory
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import platform.Foundation.NSTemporaryDirectory
import kotlin.uuid.Uuid

actual val testFileSystem: FileSystem = FileSystem.SYSTEM

actual fun newTestRoot(): Path {
    val path = NSTemporaryDirectory().toPath() / "metime-test-${Uuid.random()}"
    FileSystem.SYSTEM.createDirectories(path)
    return path
}

actual fun testDriverFactory(): DatabaseDriverFactory = NativeDatabaseDriverFactory()
