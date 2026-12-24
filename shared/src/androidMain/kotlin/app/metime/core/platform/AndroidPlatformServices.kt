package app.metime.core.platform

import android.content.Context
import android.os.StatFs
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toOkioPath
import kotlin.time.Clock as KotlinClock

/** Android adapters for the shared core (T031). */
@Suppress("LongParameterList") // Each default is a seam tests replace; callers name what they pass.
fun androidPlatformServices(
    context: Context,
    version: String,
    build: String,
    clock: Clock = Clock { KotlinClock.System.now() },
    diagnostics: DiagnosticsBridge = NoDiagnostics,
    databaseDrivers: DatabaseDriverFactory = AndroidDatabaseDriverFactory(context.applicationContext),
    root: java.io.File = java.io.File(context.filesDir, "metime"),
    // Feature 005: the app passes its Keystore-sealed store (research R5); others (tests) get none,
    // so they never share, or erase, the device's real sign-ins (US6 review).
    credentials: CredentialStore = UnavailableCredentialStore,
    supportsShows: Boolean = false,
    supportsPlaylists: Boolean = false,
    supportsMusicFolders: Boolean = false,
): PlatformServices {
    val storageRoot = root.toOkioPath()
    return PlatformServices(
        fileSystem = FileSystem.SYSTEM,
        locations = AppStorageLocations(storageRoot),
        clock = clock,
        freeSpace = FreeSpace { path -> StatFs(nearestExisting(path).toString()).availableBytes },
        appInfo =
            object : AppInfo {
                override val version = version
                override val build = build
                override val platform = Platform.ANDROID
                override val appId: String = context.packageName
            },
        databaseDrivers = databaseDrivers,
        imagePixels = ImagePixelSource { _, _ -> null },
        diagnostics = diagnostics,
        // Android has no system link-preview service (research.md R6b).
        lookup = LookupPlatform(AndroidPictureProcessor(), hasSystemLinkPreview = false),
        credentials = credentials,
        supportsShows = supportsShows,
        supportsPlaylists = supportsPlaylists,
        supportsMusicFolders = supportsMusicFolders,
    )
}

private fun nearestExisting(path: Path): Path {
    var current = path
    while (!FileSystem.SYSTEM.exists(current)) current = current.parent ?: return current
    return current
}

class AndroidDatabaseDriverFactory(
    private val context: Context,
) : DatabaseDriverFactory {
    override fun open(
        db: Path,
        foreignKeys: Boolean,
    ): SqlDriver =
        AndroidSqliteDriver(
            schema = NoOpSchema,
            context = context,
            name = db.toString(),
            callback = KeepCorruptFilesCallback(foreignKeys),
        )
}

/**
 * The core runs creation and migration itself, and a damaged database must never be deleted
 * (FR-010). Android's default corruption handler deletes the file, so this callback replaces it.
 */
private class KeepCorruptFilesCallback(
    private val foreignKeys: Boolean,
) : SupportSQLiteOpenHelper.Callback(1) {
    override fun onConfigure(db: SupportSQLiteDatabase) {
        db.enableWriteAheadLogging()
        db.setForeignKeyConstraintsEnabled(foreignKeys)
    }

    override fun onCreate(db: SupportSQLiteDatabase) = Unit

    override fun onUpgrade(
        db: SupportSQLiteDatabase,
        oldVersion: Int,
        newVersion: Int,
    ) = Unit

    override fun onDowngrade(
        db: SupportSQLiteDatabase,
        oldVersion: Int,
        newVersion: Int,
    ) = Unit

    override fun onCorruption(db: SupportSQLiteDatabase) = Unit
}
