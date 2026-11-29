package app.metime.core.feed

import app.metime.core.library.LibraryConnection
import app.metime.core.library.model.ContentItem
import app.metime.core.library.model.EnrichmentStatus
import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.Validation
import app.metime.core.library.model.toRow
import app.metime.core.platform.Clock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/** What's known about an item when it's added. */
data class NewItem(
    val kind: ItemKind,
    val source: String,
    val url: String,
    val title: String,
    val thumbnailUrl: String?,
    val durationSeconds: Long?,
)

/**
 * Adds items to the library. Used by the debug menu and UI tests now, and by capture later
 * (Constitution II). Every item is validated first (data-model.md rules).
 */
class LibraryItems internal constructor(
    private val connection: LibraryConnection,
    private val dispatcher: CoroutineDispatcher,
    private val clock: Clock,
) {
    /** Saves [item] now and returns its id. Throws a ValidationException for invalid items. */
    @Throws(Exception::class)
    suspend fun add(item: NewItem): String =
        withContext(dispatcher) {
            val now = clock.now().toEpochMilliseconds()
            val row =
                Validation.validate(
                    ContentItem(
                        id = Validation.newId(),
                        kind = item.kind,
                        source = item.source,
                        url = item.url,
                        localRef = null,
                        title = item.title,
                        thumbnailUrl = item.thumbnailUrl,
                        durationSeconds = item.durationSeconds,
                        enrichmentStatus = EnrichmentStatus.Done,
                        savedAt = now,
                        createdAt = now,
                        updatedAt = now,
                    ),
                )
            connection.database.contentItemQueries
                .insert(row.toRow())
            row.id
        }
}
