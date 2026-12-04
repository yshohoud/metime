# Contract: Shared core API for opening items

**Feature**: [spec.md](../spec.md) | **Plan**: [plan.md](../plan.md)

Additions to the shared-core API (`specs/001-app-core-settings/contracts/shared-core-api.md`).
The apps call only these. They never decide which viewer to use, record events or change an
item's state themselves (Constitution VIII, invariant 13). Kotlin signatures; through SKIE,
`suspend` is `async throws` in Swift and sealed types are exhaustive enums.

## Composition root

```kotlin
class AppCore(…) {
    // existing members unchanged
    val opener: ItemOpener
    val items: LibraryItems      // gains markFinished / markNotFinished
    val sources: SourceProfiles  // read-only: the apps' declaration tests and the menu labels
}
```

## Opening

```kotlin
class ItemOpener {
    /**
     * Chooses the viewer from the item's source profile and, when it can be opened, records
     * "opened" and returns a session. A second call for an item whose session is still open
     * returns that session (Reopened) and records nothing.
     */
    suspend fun open(itemId: String, at: Long = now()): OpenResult
}

sealed interface OpenResult {
    data class Opened(val session: ViewingSession) : OpenResult
    data class Reopened(val session: ViewingSession) : OpenResult
    data class NotOpenable(val reason: NotOpenableReason) : OpenResult
    data object NotFound : OpenResult                       // deleted meanwhile
    data class Failed(val reason: CaptureFailure) : OpenResult  // storage failure: a message, no viewer
}

class ViewingSession {
    val itemId: String
    val plan: ViewerPlan

    /**
     * The viewer is on screen. Time counts only between shown and hidden/close, so the viewer calls
     * this when it appears, including for a Reopened session that no viewer is showing yet.
     */
    suspend fun shown(at: Long = now())
    /** The viewer stopped being visible (app to background, screen locked, custom tab hidden). */
    suspend fun hidden(at: Long = now())
    /** A raw message from the embed page (contracts/embed-bridge.md). Returns what the viewer should show. */
    suspend fun playerMessage(json: String, at: Long = now()): ViewerUpdate
    /** The address "Open in <app>" should open now (with the current position for videos). */
    fun appAddress(): String?
    /** The viewer closed. Runs even when the caller is cancelled; nothing is written afterwards. */
    suspend fun close(at: Long = now())
}

sealed interface ViewerUpdate {
    data object None : ViewerUpdate
    /** The content can't be shown here: show the message and the fallbacks, in this order. */
    data class CantShow(val kind: PlayerErrorKind, val fallbacks: List<Fallback>) : ViewerUpdate
    data object Finished : ViewerUpdate          // video ended; the viewer may show the finished mark
}

enum class Fallback { TRY_AGAIN, OPEN_IN_APP_BROWSER, OPEN_IN_APP, OPEN_IN_BROWSER }
```

Fallback order (FR-007, FR-032, scenario 3.3): Facebook → `OPEN_IN_APP_BROWSER`, `OPEN_IN_APP`,
`OPEN_IN_BROWSER`; YouTube → `OPEN_IN_APP`, `OPEN_IN_BROWSER`; network errors add `TRY_AGAIN`
first. `OPEN_IN_APP` is listed only when the platform reports the app installed (the app filters
it; the core can't know).

## Finished state

```kotlin
class LibraryItems {
    // existing members unchanged
    suspend fun markFinished(itemId: String): ChangeResult       // FR-040, FR-041
    suspend fun markNotFinished(itemId: String): ChangeResult    // back to in progress or unplayed
}
sealed interface ChangeResult {
    data object Changed : ChangeResult
    data object Unchanged : ChangeResult   // already in that state, or a state from a newer version
    data object NotFound : ChangeResult
    data class Failed(val reason: CaptureFailure) : ChangeResult
}
```

`FeedItem` gains `state: ItemState` so the card menu shows "Mark as finished" or "Mark as not
finished" (it already shows `Progress.Finished`).

Swift doesn't get Kotlin default arguments: the iOS app passes `at: core.nowMillis()` so every
time comes from the core's clock (which debug builds can move). After the core closes (Erase,
restart), sessions still held by a viewer write nothing and `open` returns `NotFound`.

## Errors

- Storage failures (full disk, busy, damaged) are `Failed(reason)`; the UI shows the same messages
  as Delete (feature 003). A failure to record time spent on close is logged (kind only) and
  doesn't block closing.
- `open` never throws for a bad address or unknown source: those are `NotOpenable` or the web
  profile.
- Logs: viewer kind, result case, error kind, counts. Never titles, addresses, item ids
  (invariant 9, FR-053).
