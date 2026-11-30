package app.metime.android

import app.metime.android.library.FeedReadFailure
import app.metime.core.StartupProgress
import app.metime.core.StartupState
import app.metime.core.feed.TestPictureAddresses
import app.metime.core.library.LibrarySchema
import app.metime.core.platform.Clock
import app.metime.core.platform.DatabaseDriverFactory

/**
 * What a new core session uses, taken once when the session starts (BuildVariantHooks.takeOverrides).
 * Release builds always get the real values; debug builds may override them for one session.
 */
class SessionOverrides(
    val clock: Clock,
    val schema: LibrarySchema,
    val databaseDrivers: (real: DatabaseDriverFactory) -> DatabaseDriverFactory,
    val simulatedStartup: StartupState?,
    val simulatedProgress: StartupProgress?,
    /** Debug builds: picture addresses the feed keeps as they are (feature 002 R12). Null in release. */
    val testPictures: TestPictureAddresses? = null,
    /** Debug builds: a simulated Library read failure (feature 002 T037). Null in release. */
    val feedReadFailure: FeedReadFailure? = null,
)
