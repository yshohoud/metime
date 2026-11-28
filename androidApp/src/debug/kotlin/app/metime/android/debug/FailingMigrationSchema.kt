package app.metime.android.debug

import app.cash.sqldelight.db.SqlDriver
import app.metime.core.library.DefaultLibrarySchema
import app.metime.core.library.LibrarySchema

/** A next schema version whose migration always fails, to exercise the real rollback path. */
object FailingMigrationSchema : LibrarySchema {
    override val version: Long get() = DefaultLibrarySchema.version + 1

    override fun create(driver: SqlDriver) = DefaultLibrarySchema.create(driver)

    override fun migrate(
        driver: SqlDriver,
        fromVersion: Long,
        toVersion: Long,
    ): Unit = error("Simulated migration failure (debug menu)")
}
