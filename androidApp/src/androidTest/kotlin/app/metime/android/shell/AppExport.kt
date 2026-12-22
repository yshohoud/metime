package app.metime.android.shell

import app.metime.core.export.ExportProgress
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant

/**
 * The library as the running app sees it: its own export, read back (the user's rule: tests check
 * through the app's code, never by opening the library file). The export is the complete
 * user-visible copy of the library: items, their history, and deleted items' history.
 */
object AppExport {
    data class Item(
        val id: String,
        val url: String?,
        val title: String,
        val state: String,
        val progressSeconds: Long,
        val savedAt: Long,
        val sharedText: String?,
        val sharedFromApp: String?,
        val sharedFromBasis: String?,
    )

    data class Event(
        val itemId: String,
        val type: String,
        val occurredAt: Long,
    )

    class Library(
        /** Live items, most recently saved first, as the Library lists them. */
        val items: List<Item>,
        /** Every item's history, deleted items' included, oldest first. */
        val events: List<Event>,
        /** The ids of deleted items. */
        val deletedIds: Set<String>,
    )

    /** Exports the library with the app's own export and reads it back. */
    fun read(): Library {
        val path =
            runBlocking {
                val session = TestApp.app.session.value
                session.awaitStarted()
                val done =
                    session.core.export
                        .export()
                        .last()
                check(done is ExportProgress.Completed) { "The export failed: $done" }
                done.path
            }
        val json = JSONObject(File(path).readText())
        val deleted = json.getJSONArray("deletedItemHistory").objects()
        return Library(
            items =
                json
                    .getJSONArray("items")
                    .objects()
                    .map(::item)
                    .sortedByDescending { it.savedAt },
            events =
                (
                    json.getJSONArray("engagementEvents").objects() +
                        deleted.flatMap { it.getJSONArray("events").objects() }
                ).map { Event(it.getString("itemId"), it.getString("type"), millis(it.getString("occurredAt"))) }
                    .sortedBy { it.occurredAt },
            deletedIds = deleted.map { it.getString("id") }.toSet(),
        )
    }

    private fun item(o: JSONObject) =
        Item(
            id = o.getString("id"),
            url = o.text("url"),
            title = o.getString("title"),
            state = o.getString("state"),
            progressSeconds = o.getLong("progressSeconds"),
            savedAt = millis(o.getString("savedAt")),
            sharedText = o.text("sharedText"),
            sharedFromApp = o.text("sharedFromApp"),
            sharedFromBasis = o.text("sharedFromBasis"),
        )

    private fun JSONObject.text(name: String): String? = if (isNull(name)) null else getString(name)

    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }

    private fun millis(iso: String): Long = Instant.parse(iso).toEpochMilli()
}
