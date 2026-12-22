package app.metime.core.lookup

import app.metime.core.AppCore
import app.metime.core.export.ItemDto
import app.metime.core.fakes.FakeClock
import app.metime.core.fakes.exported
import kotlin.time.Duration.Companion.days

// Helpers shared by the lookup tests. They read what the app shows, never library rows.

/** The item as the app's export has it (title, picture address, details, visibility...). */
internal suspend fun AppCore.item(id: String): ItemDto = exported().item(id)

/** The item's stored details (metadata), as the export writes them, for `"key":value` checks. */
internal suspend fun AppCore.details(id: String): String = item(id).metadata.toString()

/**
 * Every lookup still waiting, as the app hands them out once they come due: moves [clock] past the
 * longest wait between attempts and asks for what's due. Handing out leases them (each counts as
 * an attempt), so call it only to check the outcome, at the end. A request's `attempt` is the
 * attempts already made plus one.
 */
internal suspend fun AppCore.waitingLookups(clock: FakeClock): List<LookupRequest> {
    clock.advance(2.days)
    return lookups.due(limit = 1_000)
}

/** Whether [id] still has its details to look up (a lookup step other than keeping its picture). */
internal fun List<LookupRequest>.detailsFor(id: String): List<LookupRequest> =
    filter { it.itemId == id && it.step != LookupStep.KEEP_PICTURE }

internal fun ok(
    text: String,
    finalUrl: String = "https://example.com/a",
    contentType: String = "text/html; charset=utf-8",
) = FetchResponse.Body(finalUrl, 200, contentType, text.encodeToByteArray(), truncated = false)

internal fun status(code: Int) =
    FetchResponse.Body("https://example.com/a", code, "text/html", ByteArray(0), truncated = false)
