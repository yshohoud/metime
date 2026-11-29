package app.metime.android.debug

import app.cash.sqldelight.db.SqlDriver
import app.metime.core.platform.DatabaseDriverFactory
import okio.Path

/** Database drivers that fail to open, to exercise the real "couldn't start" path (debug builds only). */
object FailingDrivers : DatabaseDriverFactory {
    override fun open(
        db: Path,
        foreignKeys: Boolean,
    ): SqlDriver = error("Simulated startup failure (debug menu)")
}
