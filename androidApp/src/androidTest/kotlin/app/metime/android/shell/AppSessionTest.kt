package app.metime.android.shell

import android.database.sqlite.SQLiteFullException
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import app.metime.android.library.Pictures
import app.metime.core.AppCore
import app.metime.core.navigation.Area
import app.metime.core.platform.AndroidDatabaseDriverFactory
import app.metime.core.platform.DatabaseDriverFactory
import app.metime.core.platform.androidPlatformServices
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import okio.Path
import okio.Path.Companion.toOkioPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Collections

/** T120: a failed library write from the shell is handled, never a crash. */
@RunWith(AndroidJUnit4::class)
class AppSessionTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Before
    fun setUp() {
        TestApp.freshInstall()
    }

    @Test
    fun aFullDiskDuringANavigationWriteDoesNotCrash() =
        runBlocking {
            val uncaught = Collections.synchronizedList(mutableListOf<Throwable>())
            val scope = CoroutineScope(SupervisorJob() + CoroutineExceptionHandler { _, error -> uncaught += error })
            val root = File(context.cacheDir, "app-session-test").apply { deleteRecursively() }
            val drivers = FullDiskOnSettingWrites(AndroidDatabaseDriverFactory(context))
            val core = AppCore(androidPlatformServices(context, "test", "1", databaseDrivers = drivers, root = root))
            val session =
                AppSession(
                    core,
                    Pictures.loader(context, File(root, "cache/images").toOkioPath()),
                    scope,
                    simulatedStartup = null,
                    simulatedProgress = null,
                )

            session.launch { navigation.recordArea(Area.PLAYLISTS) }.join()

            assertEquals("no uncaught exception", emptyList<Throwable>(), uncaught.toList())
            assertTrue("the failure was seen", drivers.failures > 0)
            session.closeAndWait()
        }

    /** Fails every settings write the way SQLite does when the disk is full. */
    private class FullDiskOnSettingWrites(
        private val real: DatabaseDriverFactory,
    ) : DatabaseDriverFactory {
        @Volatile
        var failures = 0

        override fun open(
            db: Path,
            foreignKeys: Boolean,
        ): SqlDriver {
            val delegate = real.open(db, foreignKeys)
            return object : SqlDriver by delegate {
                override fun execute(
                    identifier: Int?,
                    sql: String,
                    parameters: Int,
                    binders: (SqlPreparedStatement.() -> Unit)?,
                ): QueryResult<Long> {
                    if (sql.contains("INTO setting")) {
                        failures++
                        throw SQLiteFullException("database or disk is full")
                    }
                    return delegate.execute(identifier, sql, parameters, binders)
                }
            }
        }
    }
}
