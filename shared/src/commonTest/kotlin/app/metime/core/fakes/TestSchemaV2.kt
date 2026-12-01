package app.metime.core.fakes

import app.cash.sqldelight.db.SqlDriver
import app.metime.core.library.DefaultLibrarySchema
import app.metime.core.library.LibrarySchema

/** The schema version after the app's own (the app's plus a `rating` column), used only by tests. */
class TestSchemaV2(
    private val fail: Boolean = false,
    private val rebuildContentItem: Boolean = false,
) : LibrarySchema {
    override val version: Long = DefaultLibrarySchema.version + 1

    override fun create(driver: SqlDriver) {
        DefaultLibrarySchema.create(driver)
        driver.execute(null, "ALTER TABLE content_item ADD COLUMN rating INTEGER", 0)
    }

    override fun migrate(
        driver: SqlDriver,
        fromVersion: Long,
        toVersion: Long,
    ) {
        if (rebuildContentItem) {
            rebuild(
                driver,
            )
        } else {
            driver.execute(null, "ALTER TABLE content_item ADD COLUMN rating INTEGER", 0)
        }
        if (fail) error("simulated migration failure")
    }

    /** The standard SQLite table rebuild: new table, copy, drop, rename. Drops cascade if foreign keys are on. */
    private fun rebuild(driver: SqlDriver) {
        val columns =
            "id, kind, source, url, local_ref, title, thumbnail_url, duration_seconds, state, progress_seconds, " +
                "availability, enrichment_status, metadata, saved_at, created_at, updated_at, deleted_at, " +
                "identity_key, shared_text, shared_from_app, shared_from_basis"
        listOf(
            "CREATE TABLE content_item_new (id TEXT NOT NULL PRIMARY KEY, kind TEXT NOT NULL, source TEXT NOT NULL, " +
                "url TEXT, local_ref TEXT, title TEXT NOT NULL, thumbnail_url TEXT, duration_seconds INTEGER, " +
                "state TEXT NOT NULL DEFAULT 'unplayed', progress_seconds INTEGER NOT NULL DEFAULT 0, " +
                "availability TEXT NOT NULL DEFAULT 'available', enrichment_status TEXT NOT NULL DEFAULT 'pending', " +
                "metadata TEXT NOT NULL DEFAULT '{}', saved_at INTEGER NOT NULL, created_at INTEGER NOT NULL, " +
                "updated_at INTEGER NOT NULL, deleted_at INTEGER, identity_key TEXT, shared_text TEXT, " +
                "shared_from_app TEXT, shared_from_basis TEXT, rating INTEGER)",
            "INSERT INTO content_item_new ($columns) SELECT $columns FROM content_item",
            "DROP TABLE content_item",
            "ALTER TABLE content_item_new RENAME TO content_item",
        ).forEach { driver.execute(null, it, 0) }
    }
}
