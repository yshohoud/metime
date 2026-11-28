package app.metime.core.library

import app.cash.sqldelight.db.SqlDriver
import app.metime.db.LibraryDatabase

/** A version of the library schema. Injectable so tests can exercise migrations (T016). */
interface LibrarySchema {
    val version: Long

    fun create(driver: SqlDriver)

    fun migrate(
        driver: SqlDriver,
        fromVersion: Long,
        toVersion: Long,
    )
}

/** The schema defined by the `.sq` files and their `.sqm` migrations. */
object DefaultLibrarySchema : LibrarySchema {
    override val version: Long get() = LibraryDatabase.Schema.version

    override fun create(driver: SqlDriver) {
        LibraryDatabase.Schema.create(driver)
    }

    override fun migrate(
        driver: SqlDriver,
        fromVersion: Long,
        toVersion: Long,
    ) {
        LibraryDatabase.Schema.migrate(driver, fromVersion, toVersion)
    }
}
