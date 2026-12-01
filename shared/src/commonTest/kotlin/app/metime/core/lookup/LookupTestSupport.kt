package app.metime.core.lookup

import app.metime.core.AppCore
import app.metime.core.library.model.ContentItem
import app.metime.core.library.model.DetailsLookup
import app.metime.core.library.model.toDomain

/** Helpers shared by the lookup tests. */
internal fun AppCore.item(id: String): ContentItem =
    connection.database.contentItemQueries
        .selectById(id)
        .executeAsOne()
        .toDomain()

internal fun AppCore.lookupsFor(id: String): List<DetailsLookup> =
    connection.database.detailsLookupQueries
        .forItem(id)
        .executeAsList()
        .map { it.toDomain() }

internal fun ok(
    text: String,
    finalUrl: String = "https://example.com/a",
    contentType: String = "text/html; charset=utf-8",
) = FetchResponse.Body(finalUrl, 200, contentType, text.encodeToByteArray(), truncated = false)

internal fun status(code: Int) =
    FetchResponse.Body("https://example.com/a", code, "text/html", ByteArray(0), truncated = false)
