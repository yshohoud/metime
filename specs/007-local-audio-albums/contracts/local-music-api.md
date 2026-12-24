# Contract: core API for local music (app ↔ core)

Kotlin in `app.metime.core.music`, exposed to Swift through SKIE like `Shows`. Suspend functions
run on the library thread; none throws for an expected outcome (typed results, Constitution XI).

## AppCore.music: Music

```kotlin
suspend fun addFolder(platformRef: String, displayName: String?): AddFolderResult
// Added(folderId) | AlreadyAdded(folderId, albumItemIds) | Failed(StorageFailure)

fun folders(): Flow<List<MusicFolder>>
suspend fun removeFolderGrantIfUnused(folderId: String): String?   // returns platformRef to release

// Scanning (contracts/folder-scan.md)
suspend fun beginScan(folderId: String, reason: ScanReason): ScanTicket?   // null: one already runs or ran < 5 min ago
suspend fun listing(ticket: ScanTicket, files: List<ListedFile>): List<String>     // fileRefs whose tags are needed
suspend fun tags(ticket: ScanTicket, batch: List<ReadFile>): BatchResult           // albums added/changed so far
suspend fun finishScan(ticket: ScanTicket, complete: Boolean): ScanSummary          // removes gone files only when complete
suspend fun setAccess(folderId: String, access: FolderAccess)                       // ok | unreachable | revoked
suspend fun replaceRef(folderId: String, platformRef: String)                       // picked again / stale bookmark refreshed

// Albums
fun album(itemId: String): Flow<AlbumScreen?>      // album + ordered tracks + skipped + folder access
suspend fun markTrack(trackId: String, finished: Boolean): ChangeResult
```

- `ScanReason`: `ADDED`, `OPENED`, `FOREGROUND`.
- `ListedFile(fileRef, sortPath, size, modifiedAt)`; `ReadFile(fileRef, tags: TrackTags?, cover:
  CoverCandidate?, playable: Boolean, skip: SkipReason?)` (see folder-scan.md).
- `ScanSummary(albumsAdded, albumsChanged, tracksRemoved, skipped)` drives the "reading" banner.

## Listening (existing): additions

```kotlin
suspend fun playAlbum(itemId: String, fromTrackId: String? = null): PlayPlan
suspend fun nextTrack(trackId: String): NextTrack?      // honours Play next automatically
```

```kotlin
data class PlayPlan.LocalAlbum(
    val session: ListeningSession,        // music rules: never finished by listening (R7)
    val folderRefs: Map<String, String>,  // folderId -> platformRef, so the app can open scopes
    val tracks: List<QueuedTrack>,        // playable, in order
    val startIndex: Int,
    val startAtSeconds: Long,
    val albumTitle: String?,              // null: app shows its "Unknown album"
    val artist: String?, val artistKind: ArtistKind,
    val coverPath: String?,
) : PlayPlan
data class QueuedTrack(val trackId: String, val folderId: String, val fileRef: String,
    val title: String?, val number: Int?, val artist: String?, val durationSeconds: Long?)
```

- `PlayPlan.NotPlayable(reason = FOLDER_UNREACHABLE | FOLDER_REVOKED | NO_PLAYABLE_TRACKS)`.
- The session receives the same player facts as episodes (started, position, paused, ended,
  stopped) plus `trackChanged(trackId)`; it records events with `track_id` and moves
  `resume_track_id`.

## Library feed (existing)

- `FeedItem` for an album: kind `ALBUM`, `collection = AlbumSummary(trackCount, artist?,
  artistKind, year?)`, `length` = album length, `availability`. Filters: Type → Audio.
