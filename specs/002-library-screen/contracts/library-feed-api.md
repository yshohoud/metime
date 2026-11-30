# Contract: Library feed (shared core API)

Additions to feature 001's [shared-core API](../../001-app-core-settings/contracts/shared-core-api.md).
Written in Kotlin; through SKIE, `Flow` is an `AsyncSequence` and `suspend` is `async throws` in
Swift. Versioned with the code and reviewed like an external contract.

## Entry points on `AppCore`

```kotlin
class AppCore {
    // … feature 001 …
    val libraryFeed: LibraryFeed        // available once the library is open
    val items: LibraryItems             // available once the library is open
    val cardColors: CardColors          // needs no library

    /** Debug builds and tests only, set before start(): addresses the feed keeps as they are. */
    var testPictures: TestPictureAddresses?
}
```

## `LibraryFeed`

```kotlin
class LibraryFeed {
    /** The first page, newest first. */
    @Throws(Exception::class)
    suspend fun firstPage(limit: Int = PAGE_SIZE): FeedPage

    /** The page after [cursor]: items saved earlier, or saved at the same time with a smaller id. */
    @Throws(Exception::class)
    suspend fun pageAfter(cursor: FeedCursor, limit: Int = PAGE_SIZE): FeedPage

    /** The up to [limit] newer items closest to [cursor], newest first (Android Paging prepends). */
    @Throws(Exception::class)
    suspend fun pageBefore(cursor: FeedCursor, limit: Int = PAGE_SIZE): FeedPage

    /**
     * Every item from the top down to and including [anchor]'s position, then up to [limit] more
     * items after it (so the screen below the anchor is filled), for reloading after a change
     * without jumping. Works by position (savedAt, id), so it also works when the anchor item
     * itself was removed: the list then continues with its neighbours. `next` continues after the
     * last item returned.
     */
    @Throws(Exception::class)
    suspend fun pagesThrough(anchor: FeedCursor, limit: Int = PAGE_SIZE): FeedPage

    /**
     * Emits whenever items or notes change. Collect only while the Library is on screen. It
     * doesn't complete when the library closes: after erase or a restart, read `core.libraryFeed`
     * again and collect the new one.
     */
    val changes: Flow<Unit>

    companion object { const val PAGE_SIZE = 60 }
}

/** next: older items continue after it (null: end). previous: newer items before it (null: top). */
data class FeedPage(val items: List<FeedItem>, val next: FeedCursor?, val previous: FeedCursor? = null)
```

Rules:

- Every item appears exactly once across pages, newest first; equal `savedAt` values are ordered
  by `id` descending (FR-001, FR-002).
- All reads run on the core's library thread; callers never block (review invariant 17).
- `limit` must be at least 1 (IllegalArgumentException otherwise).
- Storage or corruption errors are thrown as exceptions (not empty pages); the UI shows them
  (research.md R11).
- `FeedItem`, `SourceInfo`, `ItemLength`, `Progress`, `SavedAgo` and `Availability` are defined in
  [data-model.md](../data-model.md).
- `savedAgo` is computed when the page is read. To keep labels current without re-reading, apps
  call the core's `savedAgo(savedAt, now)` with `AppCore.nowMillis()` ticking once a minute (and on
  returning to the app). Pages are re-read only on `changes` and on coming back to the Library.
- `FeedCursor` is created by the core for every item (`FeedItem.cursor`), so the apps can anchor on
  any visible item.

## `LibraryItems`

```kotlin
class LibraryItems {
    /** Saves an item now (validated) and returns its id. Debug menu and UI tests now, capture later. */
    @Throws(Exception::class)
    suspend fun add(item: NewItem): String
}

data class NewItem(val kind: ItemKind, val source: String, val url: String, val title: String,
                   val thumbnailUrl: String?, val durationSeconds: Long?)
```

## `CardColors`

```kotlin
class CardColors {
    /** Colours already known for [pictureAddress] (memory, then disk), or null. Off the main thread. */
    fun known(pictureAddress: String): ContentPalettes?

    /** Colours already in memory, or null; never touches the disk, so it's safe while composing. */
    fun remembered(pictureAddress: String): ContentPalettes?

    /** Works out the colours from a downsampled picture (≤ 128 × 128 ARGB), remembers and returns them. Off the main thread. */
    @Throws(Exception::class)
    suspend fun learn(pictureAddress: String, pixels: IntArray, width: Int, height: Int): ContentPalettes

    /** Placeholder colours for a kind (no picture, or not loaded yet). */
    fun forKind(kind: ItemKind): ContentPalettes

    /** Core-internal: forgets every colour in memory and discards work still running. Erase calls it. */
    internal suspend fun clear()
}
```

Rules: every palette meets WCAG AA (feature 001 FR-015b); `learn` never throws for bad pixels (it
falls back to `forKind`), only for unexpected errors; cache files are in
`AppStorageLocations.paletteCacheDir`.

## `SourceCatalog`

```kotlin
object SourceCatalog {
    fun lookup(source: String, kind: ItemKind): SourceInfo
}
```

Known keys: `youtube`, `tiktok`, `instagram`, `facebook`, `x`, `threads`, `spotify`, `podcast`,
`rss`, `web`, `local_folder`. Matching is case-insensitive. Anything else gets the generic icon for
`kind`.

`TestPictureAddresses` is a `fun interface allows(address): Boolean` supplied by the app. The core
knows no test address of its own (release builds contain none, invariant 15).

## Locations

`AppStorageLocations` adds `imageCacheDir = cacheDir / "images"` and
`paletteCacheDir = cacheDir / "palettes"`. The apps pass `imageCacheDir` to their image loaders.

## Erase

Before calling the core's erase, each app cancels picture requests and clears its image loader's
memory and disk caches, so nothing downloaded during the erase lands in the new empty cache and no
old picture stays on screen. `AppCore.eraseAll` calls `cardColors.clear()` before deleting
`cache/`.

## UI contract (both apps)

| Element | Test identifier (iOS `accessibilityIdentifier` / Android `testTag`) |
|---------|-----------------------------------------------------------------------|
| The Library grid | `library_feed` |
| A card | `feed_item_<id>` |
| Unavailable dialog | `dialog_unavailable` (Android); the alert titled "This item is unavailable" (iOS) |
| Picture shown (tests only) | Android: the card's `PictureShown` semantics property; iOS: `picture_shown_<id>` with `-metime-test-markers YES` (debug builds) |
| Load error banner / screen | `banner_feed_error`, `screen_feed_error`, Try again `button_feed_retry` |
| Empty state (feature 001) | `empty_library` |

Each card is **one** accessibility element, so its parts (picture, badge, progress bar, source icon,
notes mark) have no identifiers of their own: tests check the card's label, and screenshots check
the visuals. Its label is read in this order: title, kind, source,
length, progress, saved time, "has notes" (when it does), "unavailable" (when it is). Example:
"How to brew pour-over coffee, video, YouTube, 10 minutes, half watched, saved 2 days ago, has
notes."
