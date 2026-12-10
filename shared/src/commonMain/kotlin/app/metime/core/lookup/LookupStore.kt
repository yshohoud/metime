package app.metime.core.lookup

import app.metime.core.library.LibraryConnection
import app.metime.core.library.model.ContentItem
import app.metime.core.library.model.DetailsLookup
import app.metime.core.library.model.EnrichmentStatus
import app.metime.core.library.model.LookupPurpose
import app.metime.core.library.model.Validation
import app.metime.core.library.model.toDomain
import app.metime.core.library.model.toRow
import app.metime.core.platform.PlatformServices
import kotlinx.serialization.json.JsonPrimitive

/** The lookup's reads and writes on one open library: items, the lookup queue and kept pictures. */
internal class LookupStore(
    private val platform: PlatformServices,
    val library: LibraryConnection,
) {
    private val db = library.database
    private val pictures = KeptPictures(platform)

    fun now(): Long = platform.clock.now().toEpochMilliseconds()

    fun item(id: String): ContentItem? =
        db.contentItemQueries
            .selectById(id)
            .executeAsOneOrNull()
            ?.toDomain()

    /** Writes the item's lookup-owned fields, validated first (invariant 4). */
    fun write(item: ContentItem) {
        val valid = Validation.validate(item)
        db.contentItemQueries.updateDetails(
            kind = valid.kind.raw,
            title = valid.title,
            thumbnailUrl = valid.thumbnailUrl,
            durationSeconds = valid.durationSeconds,
            metadata = valid.metadata,
            enrichmentStatus = valid.enrichmentStatus.raw,
            identityKey = valid.identityKey,
            visibility = valid.visibility?.raw,
            embeddable = valid.embeddable?.let { if (it) 1L else 0L },
            updatedAt = valid.updatedAt,
            id = valid.id,
        )
    }

    fun <T> transaction(block: () -> T): T = db.transactionWithResult { block() }

    fun remove(
        itemId: String,
        purpose: LookupPurpose,
    ) = db.detailsLookupQueries.remove(itemId, purpose.raw)

    fun liveIdWithIdentity(key: String): String? = db.contentItemQueries.liveIdByIdentity(key).executeAsOneOrNull()

    /** Schedules the next attempt, or gives up after the last (FR-016). */
    fun retryOrGiveUp(
        item: ContentItem,
        purpose: LookupPurpose,
        attempt: Int,
        outcome: String,
    ) {
        val now = now()
        val next = RetrySchedule.nextAttemptAt(attempt, now)
        if (next == null) {
            remove(item.id, purpose)
            if (purpose ==
                LookupPurpose.Details
            ) {
                write(item.copy(enrichmentStatus = failedUnlessDone(item), updatedAt = now))
            }
        } else {
            db.detailsLookupQueries.reschedule(attempt.toLong(), next, outcome, now, item.id, purpose.raw)
        }
    }

    /** A looked-up-again item keeps what an earlier attempt found: Done stays Done when this one fails. */
    fun failedUnlessDone(item: ContentItem): EnrichmentStatus =
        if (item.enrichmentStatus == EnrichmentStatus.Done) EnrichmentStatus.Done else EnrichmentStatus.Failed

    fun queueKeepPicture(itemId: String) {
        val now = now()
        val lookup = DetailsLookup(itemId, LookupPurpose.KeepPicture, 0, now, null, now, now)
        db.detailsLookupQueries.insertIfAbsent(Validation.validate(lookup).toRow())
    }

    /** Counts the attempt and keeps the lookup from being handed out again until [until] (review M4). */
    fun lease(
        itemId: String,
        purpose: LookupPurpose,
        attempt: Int,
        until: Long,
    ) = db.detailsLookupQueries.lease(attempt.toLong(), until, now(), itemId, purpose.raw)

    /**
     * Where a short or wrapped link really leads (research.md R4): adopted only when the item's key is
     * still a generic short-link key and the destination is a recognised item, never otherwise
     * (review H4: a login or consent redirect must not change what the item is). Null keeps the key.
     */
    fun resolvedIdentity(
        item: ContentItem,
        resolved: String?,
    ): String? = adoptableIdentity(item, resolved)?.takeIf { liveIdWithIdentity(it) == null }

    /** [resolvedIdentity] before checking whether another live item already has it (research.md R5). */
    fun adoptableIdentity(
        item: ContentItem,
        resolved: String?,
    ): String? {
        val current = item.identityKey ?: return null
        if (resolved == null || resolved == current) return null
        val host = hostOf(current)
        val shortLink = host in SHORT_LINK_HOSTS || (host == "facebook.com" && "/share/" in current)
        // A generic destination counts too (an article behind t.co), unless it's a login or consent page
        // or still the wrapper itself (re-review M5).
        val generic = resolved.startsWith("https://")
        val usable = !generic || (hostOf(resolved) != host && !looksLikeAGate(resolved))
        return resolved.takeIf { shortLink && usable }
    }

    private companion object {
        /** Short-link and wrapper hosts whose identity is learned from the redirect (research.md R4). */
        val SHORT_LINK_HOSTS = setOf("vm.tiktok.com", "vt.tiktok.com", "fb.watch", "spotify.link", "t.co")
    }

    fun isPictureKept(item: ContentItem): Boolean = Metadata.isPictureKept(item.metadata) && pictures.exists(item.id)

    /** Stores the card picture and marks it kept (with the step that found it, if known). False if unusable. */
    fun keep(
        item: ContentItem,
        encoded: ByteArray,
        step: Int?,
    ): Boolean {
        if (!pictures.store(item.id, encoded)) return false
        val metadata =
            Metadata.with(
                item.metadata,
                mapOf(
                    "picture_kept" to JsonPrimitive(true),
                    "picture_step" to step?.let(::JsonPrimitive),
                ),
            )
        write(item.copy(metadata = metadata, updatedAt = now()))
        return true
    }
}

/** The attempts made so far for [itemId]'s [purpose] lookup, or null when it has none waiting. */
internal fun LookupStore.attempts(
    itemId: String,
    purpose: LookupPurpose,
): Int? =
    library.database.detailsLookupQueries
        .forItem(itemId)
        .executeAsList()
        .firstOrNull { it.purpose == purpose.raw }
        ?.attempts
        ?.toInt()

private fun hostOf(key: String): String = key.removePrefix("https://").substringBefore('/').substringBefore('?')

/** A login or consent page a redirect may end at instead of the content. */
private fun looksLikeAGate(key: String): Boolean {
    val host = hostOf(key)
    val path = key.removePrefix("https://").substringAfter('/', "").lowercase()
    return GATE_HOST_PREFIXES.any(host::startsWith) || GATE_PATHS.any { path.startsWith(it) || "/$it" in path }
}

private val GATE_HOST_PREFIXES = listOf("accounts.", "consent.", "login.", "auth.")
private val GATE_PATHS = listOf("login", "accounts/login", "signin", "consent")
