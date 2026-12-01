package app.metime.core.fakes

import app.metime.core.platform.DatabaseDriverFactory
import app.metime.core.platform.JvmDatabaseDriverFactory
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toOkioPath
import okio.Path.Companion.toPath
import java.nio.file.Files

actual val testFileSystem: FileSystem = FileSystem.SYSTEM

actual fun newTestRoot(): Path = Files.createTempDirectory("metime-test").toOkioPath()

actual fun testDriverFactory(): DatabaseDriverFactory = JvmDatabaseDriverFactory()

// JVM tests run in the shared module's folder.
actual fun testResourcesDir(): Path = "src/commonTest/resources".toPath()
