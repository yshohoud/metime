package app.metime.android.share

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File

/** Reads the library file directly, read-only, so tests can check what was saved (test code only). */
object LibraryRows {
    data class Item(
        val id: String,
        val url: String?,
        val title: String,
        val sharedText: String?,
        val enrichmentStatus: String,
        val sharedFromApp: String? = null,
        val sharedFromBasis: String? = null,
    )

    data class Lookup(
        val attempts: Long,
        val lastOutcome: String?,
        val nextAttemptAt: Long,
    )

    private fun <T> read(
        context: Context,
        block: (SQLiteDatabase) -> T,
    ): T {
        val file = File(context.filesDir, "metime/library.db")
        val db = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY)
        return try {
            block(db)
        } finally {
            db.close()
        }
    }

    fun items(context: Context): List<Item> =
        read(context) { db ->
            db
                .rawQuery(
                    "SELECT id, url, title, shared_text, enrichment_status, shared_from_app, shared_from_basis " +
                        "FROM content_item ORDER BY saved_at DESC",
                    null,
                ).use { c ->
                    buildList {
                        while (c.moveToNext()) {
                            add(
                                Item(
                                    c.getString(0),
                                    c.getString(1),
                                    c.getString(2),
                                    c.getString(3),
                                    c.getString(4),
                                    c.getString(5),
                                    c.getString(6),
                                ),
                            )
                        }
                    }
                }
        }

    fun lookups(
        context: Context,
        itemId: String,
    ): List<Lookup> =
        read(context) { db ->
            db
                .rawQuery(
                    "SELECT attempts, last_outcome, next_attempt_at FROM details_lookup WHERE item_id = ?",
                    arrayOf(itemId),
                ).use { c ->
                    buildList { while (c.moveToNext()) add(Lookup(c.getLong(0), c.getString(1), c.getLong(2))) }
                }
        }
}
