# Contract: Playlists core API

What the shared core offers the apps (Kotlin, exported to Swift through SKIE). The apps render
state and forward actions; every rule lives behind this API (Constitution VIII). All functions are
`suspend` unless they return a `Flow`/`StateFlow`; all writes return typed results, never throw for
expected outcomes (Constitution XI).

## Playlists (`app.metime.core.playlists.Playlists`)

| Function | Returns | Notes |
|----------|---------|-------|
| `list(): Flow<List<Playlist>>` | live playlists, most recently changed first | FR-002 |
| `get(playlistId): Flow<Playlist?>` | one playlist | null once deleted |
| `entries(playlistId, after?, limit): List<PlaylistEntry>` | a page of visible entries in order | keyset on position (R11) |
| `entriesFlow(playlistId): Flow<Unit>` | change signal for the open playlist screen | the screen re-reads its pages |
| `create(name): CreateResult` | `Created(playlist)` · `NameEmpty` · `NameTooLong` · `NameTaken` · `Failed(reason)` | FR-001 |
| `rename(playlistId, name): RenameResult` | `Renamed` · `NameEmpty` · `NameTooLong` · `NameTaken` · `NotFound` · `Failed` | FR-003 |
| `delete(playlistId): DeleteResult` | `Deleted` · `NotFound` · `Failed` | soft delete, stops a live play-through of it (FR-003, Story 5) |
| `undoDelete(playlistId): UndoResult` | `Restored` · `NotFound` · `NameTaken` (a live playlist took the name meanwhile) · `Failed` | |
| `choices(target): List<PlaylistChoice>` | playlists with `contains` for this target, most recent first | for the add sheet (FR-010) |
| `add(playlistId, target): AddResult` | `Added(name)` · `AlreadyThere(name)` · `Full(limit)` · `NotFound` · `Failed` | at the end (FR-011, FR-013) |
| `createAndAdd(name, target): CreateResult` | as `create`, with the target added | "New playlist" in the add sheet |
| `move(playlistId, entryId, toIndex): MoveResult` | `Moved` · `NotFound` · `Failed` | drag and screen-reader moves (FR-030) |
| `remove(playlistId, entryId): RemoveResult` | `Removed(RemovedEntry)` · `NotFound` · `Failed` | FR-031 |
| `undoRemove(token: RemovedEntry): UndoResult` | `Restored` · `NotFound` (playlist gone) · `Full` (at the limit again) · `Failed` | same position |

`target` is `PlaylistTarget.Item(itemId)` or `PlaylistTarget.Episode(episodeId)`. Adding a show
item returns `NotAddable`; the apps never offer it (FR-014).

## Play-through (`app.metime.core.playlists.PlaylistPlayback`)

One live play-through (research R6).

| Member | Notes |
|--------|-------|
| `state: StateFlow<PlayThrough?>` | null when idle; otherwise playlist, entry, `index`/`count`, `fromBeginning`, `step` |
| `play(playlistId, fromEntryId? = null, fromBeginning = false): PlayResult` | `Started` · `Empty` · `AllFinished` · `NotFound` · `Failed`. Without `fromEntryId`, starts at the resume place or the first unfinished entry (FR-040) |
| `next()` / `previous(positionSeconds)` | FR-042, FR-043 |
| `itemEnded(target)` | from the player's or viewer's end of an item (005 ended, 004 `ViewerUpdate.Finished`) |
| `itemFailed(target)` | passes over with a message (FR-046); a report about an entry already left changes nothing |
| `handedOff()` | the app opened the current entry in its source's app (`open.in_source_app`): the play-through waits on it until the user taps Next in MeTime (research R2) |
| `foreground(isInFront)` | the app reports when MeTime comes to or leaves the front (R7) |
| `stop()` | keeps the place (FR-048) |

`step` tells the app what to do:

| Step | App does |
|------|----------|
| `Listen(episodeId)` | `Listening.play(episodeId)` and its player; next/previous on system controls |
| `Watch(itemId)` | opens the item as from the Library: the embed viewer (reused if open), or the source's app when `open.in_source_app` is on and the app is installed, then `handedOff()` |
| `OpenAndWait(target)` | opens the item as from the Library (reader, embedded post, in-app browser with "Next in playlist", or its source's app per `open.in_source_app`, then `handedOff()`) |
| `WaitingInBackground(target)` | system media controls show "Up next: <title>", paused; opens it when MeTime is in front again |
| `Ended` | closes the playlist bar; nothing else plays |

Every app-side start outside the playlist (`Listening.play`, `ItemOpener.open` from the Library or a
show) calls `PlaylistPlayback.stop()` first, through the core, not the UI.

## Share confirmation (`app.metime.core.capture`)

| Function | Notes |
|----------|-------|
| `CaptureOutcome.Saved(itemId)`, `AlreadySaved(itemId)` | the app offers "Add to playlist" with `Playlists.choices/add/createAndAdd` |
| `CaptureInbox.choosePlaylists(entryId, playlistIds)` | for `Queued`: the choice rides with the inbox entry and is applied on drain (R8) |

## Errors

`Failed(reason)` carries the library's existing `CaptureFailure`-style reasons (out of space,
storage error); each app shows its plain message. Nothing in results carries names in a way that
reaches logs (R12).
