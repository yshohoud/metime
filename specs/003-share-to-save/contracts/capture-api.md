# Contract: Shared core API for capture, details lookup and delete

**Feature**: [spec.md](../spec.md) | **Plan**: [plan.md](../plan.md)

Additions to the shared-core API (`specs/001-app-core-settings/contracts/shared-core-api.md`).
The apps call only these; they never touch the library, the inbox files or parse links
themselves (Constitution VIII, invariant 13). Kotlin signatures; through SKIE, `suspend` is
`async throws` in Swift and sealed types are exhaustive enums.

## Composition root

```kotlin
class AppCore(…) {
    // existing members unchanged
    val capture: CaptureService
    val lookups: DetailsLookupService
    val items: LibraryItems              // gains delete / undoDelete

    /** iOS: another process (the Share Extension) changed the library or the inbox. */
    suspend fun libraryChangedElsewhere()
}

/** Small entry point for the iOS Share Extension: no repair, no migration, no diagnostics. */
class CaptureCore(platform: PlatformServices) : AutoCloseable {
    suspend fun capture(payload: SharePayload, deadlineMillis: Long = 700): CaptureOutcome
    /** The first lookup request to hand to a background URLSession, if the source has one. */
    suspend fun backgroundLookupRequest(itemId: String): LookupRequest?
}
```

`CaptureCore` opens the library only if its stored schema version equals the app's and it opens
cleanly; otherwise `capture` writes the inbox entry and returns `Queued` (research R1, R11).

## Capture

```kotlin
data class SharePayload(
    val url: String?,          // the platform's separate URL field
    val text: String?,         // shared text
    val subject: String?,      // shared title/subject
    val reportedApp: String?,  // Android package of the sending app, if reported
    val preview: SharedPreview?, // what the sharing app handed over (research R6a)
)

data class SharedPreview(
    val title: String?,
    val image: ByteArray?,     // encoded image bytes read by the entry point; decoded and resized in the core
)

class CaptureService {
    /**
     * Writes the share to the inbox, then applies it to the library within [deadlineMillis].
     * Never throws for expected failures: they are outcomes (Constitution XI).
     */
    suspend fun capture(payload: SharePayload, deadlineMillis: Long = 700): CaptureOutcome

    /** Applies every inbox entry still waiting (startup, wake-up, libraryChangedElsewhere). */
    suspend fun drainInbox(): DrainReport   // applied, alreadySaved, quarantined counts
}

sealed interface CaptureOutcome {
    data class Saved(val itemId: String) : CaptureOutcome
    data class AlreadySaved(val itemId: String) : CaptureOutcome
    data object Queued : CaptureOutcome                  // safe in the inbox; shown as "Saved"
    data object NoLink : CaptureOutcome                  // FR-004
    data class UnsupportedLink(val reason: LinkProblem) : CaptureOutcome   // not http(s), malformed, too long
    data class Failed(val reason: CaptureFailure) : CaptureOutcome         // OutOfSpace, StorageError
}
```

Guarantees (tested in the core):

- Before `capture` returns anything but `NoLink`/`UnsupportedLink`/`Failed`, the share is durable
  (inbox file or committed transaction).
- `Saved` and `AlreadySaved` mean the library transaction committed, including the `saved` event
  and the queued lookup (FR-007).
- Applying the same inbox entry twice changes nothing the second time.
- Items marked as deleted never produce `AlreadySaved` (FR-032).
- `capture` sends nothing over the network (FR-005).

## Details lookup

```kotlin
class DetailsLookupService {
    /** Lookups due at or before now, oldest first. */
    suspend fun due(limit: Int = 10): List<LookupRequest>
    /** When the next lookup is due, or null if none are pending. */
    suspend fun nextDueAt(): Long?
    /**
     * Feed a step's response back. Keeps what's found at once (FR-015b) and returns the next step
     * of this attempt, if any: the app runs `next` the same way until it's null.
     */
    suspend fun complete(request: LookupRequest, response: FetchResponse): LookupProgress
    /** The device has no connection: the attempt isn't counted (FR-017). */
    suspend fun skippedOffline(request: LookupRequest)
    /** The Library's loader fetched this picture for an on-screen card whose picture isn't kept yet (FR-015b). */
    suspend fun keepShownPicture(itemId: String, bytes: ByteArray)
}

data class LookupProgress(val result: LookupResult, val next: LookupRequest?)

data class LookupRequest(
    val itemId: String,
    val step: LookupStep,       // SourceDetails (2), SystemLinkPreview (3, iOS), OwnPage (4), KeepPicture
    val url: String,            // https only (see details-lookup.md); for SystemLinkPreview, the item's link
    val maxBytes: Long,
    val accept: String,
    val attempt: Int,
    // foundTitle, foundPicture, foundAnything, sawRetryableFailure: carried between the steps of
    // one attempt; apps pass the request back unchanged.
)

sealed interface FetchResponse {
    data class Body(val finalUrl: String, val status: Int, val contentType: String?, val bytes: ByteArray, val truncated: Boolean) : FetchResponse
    data class Failure(val kind: FetchFailure) : FetchResponse   // Timeout, Network, BlockedRedirect, TooLarge, NotText
    /** iOS step 3: what LPMetadataProvider returned (image already encoded by the app). */
    data class SystemPreview(val title: String?, val image: ByteArray?) : FetchResponse
}

/** Android has no system link-preview service: the core never issues SystemLinkPreview there. */
```

Each app also supplies `PlatformServices.lookup = LookupPlatform(pictures, hasSystemLinkPreview)`:
a `PictureProcessor` that decodes a picture with a pixel limit, scales it to 1,280 px on its long side
and encodes JPEG (Android `BitmapFactory`/`Bitmap.compress`, iOS ImageIO), and whether the platform
has a system link-preview service (iOS only).

The platform `DetailsFetcher` adapters (OkHttp, URLSession) follow
[details-lookup.md](./details-lookup.md) and contain no parsing or decisions.

## Delete and undo

```kotlin
class LibraryItems {
    /** Marks the item as deleted (hidden at once) and cancels its lookup. FR-028–FR-030. */
    suspend fun delete(itemId: String): DeleteResult       // Deleted, NotFound, Failed(StorageError)
    /** Clears the mark; the item returns exactly as it was, and a pending lookup is queued again. FR-029. */
    suspend fun undoDelete(itemId: String): UndoResult     // Restored, NotFound, Failed(StorageError)
}
```

`LibraryFeed` pages, counts and `changes` exclude items marked as deleted; `changes` emits after
`delete`, `undoDelete`, captures, bumps, merges and applied lookups.

## Erase

`EraseService` also deletes `<root>/inbox/`. Startup step order gains "drain the inbox" after the
library opens (feature 001 Startup, step 5).
