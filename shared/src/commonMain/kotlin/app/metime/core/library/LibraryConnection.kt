package app.metime.core.library

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.metime.db.LibraryDatabase

/**
 * An open library (T026). The schema version is kept in `library_meta`, because the Android and
 * iOS drivers manage SQLite's `user_version` themselves.
 */
class LibraryConnection internal constructor(
    val driver: SqlDriver,
) : AutoCloseable {
    val database: LibraryDatabase = LibraryDatabase(driver)

    override fun close() {
        driver.close()
    }

    companion object {
        private const val SCHEMA_VERSION_KEY = "schema_version"

        /** The stored schema version, or 0 for a database with no schema yet. */
        fun schemaVersion(driver: SqlDriver): Long {
            if (!hasTable(driver, "library_meta")) return 0
            return driver
                .executeQuery(
                    null,
                    "SELECT value FROM library_meta WHERE key = ?",
                    { cursor ->
                        QueryResult.Value(if (cursor.next().value) cursor.getString(0)?.toLongOrNull() else null)
                    },
                    1,
                ) { bindString(0, SCHEMA_VERSION_KEY) }
                .value ?: 0
        }

        internal fun setSchemaVersion(
            driver: SqlDriver,
            version: Long,
        ) {
            driver.execute(null, "INSERT OR REPLACE INTO library_meta (key, value) VALUES (?, ?)", 2) {
                bindString(0, SCHEMA_VERSION_KEY)
                bindString(1, version.toString())
            }
        }

        internal fun hasTable(
            driver: SqlDriver,
            table: String,
        ): Boolean =
            driver
                .executeQuery(
                    null,
                    "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ?",
                    { cursor -> QueryResult.Value(cursor.next().value) },
                    1,
                ) { bindString(0, table) }
                .value

        /** `PRAGMA quick_check`: true when SQLite reports exactly "ok". */
        internal fun quickCheck(driver: SqlDriver): Boolean =
            driver
                .executeQuery(
                    null,
                    "PRAGMA quick_check",
                    { cursor ->
                        val results = mutableListOf<String?>()
                        while (cursor.next().value) results += cursor.getString(0)
                        QueryResult.Value(results)
                    },
                    0,
                ).value == listOf("ok")

        /**
         * Moves everything from the WAL into the main file. Returns false when SQLite reports the
         * checkpoint was blocked (`busy`); callers then copy the side files too.
         */
        internal fun checkpoint(driver: SqlDriver): Boolean =
            driver
                .executeQuery(null, "PRAGMA wal_checkpoint(TRUNCATE)", { cursor ->
                    // Columns: busy, log frames, checkpointed frames.
                    QueryResult.Value(!cursor.next().value || cursor.getLong(0) == 0L)
                }, 0)
                .value
    }
}
