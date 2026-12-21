# Contract: folder access and scanning (app adapters)

What each app implements. The core never touches files; the apps never decide names, grouping,
order or state.

## FolderAccess

| | Android | iOS |
|---|---|---|
| Pick | `OpenDocumentTree`, then `takePersistableUriPermission(READ)` | `.fileImporter([.folder])`, scope open → `bookmarkData(.minimalBookmark)` → close |
| platformRef | tree URI string | bookmark data, base64 |
| Check | in `persistedUriPermissions`? then query the root document | resolve bookmark (`isStale` → refresh via `replaceRef`), `checkResourceIsReachable`, start scope |
| Unreachable | `FileNotFoundException`, `IllegalArgumentException`, null cursor | resolve error (no such file / volume), not reachable |
| Revoked | not persisted, or `SecurityException` | resolves but scope won't start, or permission error |
| Release | `releasePersistableUriPermission` (from `removeFolderGrantIfUnused`) | drop the bookmark |

Only the exceptions named are caught (Constitution XI). Every iOS scope start that succeeds is
stopped by the same owner (`SecurityScope`).

## Walk (ListedFile)

- Background only. Android: `DocumentsContract` child queries with an explicit stack; iOS: one
  coordinated read, `FileManager.enumerator` with prefetched keys, hidden files and packages skipped.
- Audio by type (`audio/*`, UTType `.audio`), extension as fallback. Pictures are noted per folder
  as cover candidates.
- `ListedFile.fileRef`: Android document id; iOS relative path. `sortPath`: relative path.
- Listing is sent to the core in pages of up to 500.

## Read (ReadFile)

```text
TrackTags(
  title, artist, album, albumArtist: String?        // raw strings; the core cleans them (R8)
  trackNumber, discNumber: String?                   // raw "3/12" or "3"; iTunes binary → "3/12" by the app
  date: String?                                      // raw: "1987", "2005-01-25T00:00:00Z"
  genre: String?                                     // raw: "Rock", "(17)", "17"
  durationMillis: Long?
)
CoverCandidate(jpegPath)                             // the app wrote a reduced JPEG (≤ 1024 px) to the core's temp dir
```

- **Allow-list only.** Android: Media3 `MetadataRetriever` → `MediaMetadata.populateFromMetadata`
  (never raw entries). iOS: `AVMetadataItem.metadataItems(from:filteredByIdentifier:)` with the
  identifiers in research R6. Nothing else in the file is read, kept or logged (FR-016).
- `playable`: Android by supported container/codec (WMA → false); iOS `load(.isPlayable)`.
- A file whose tags can't be read: `tags = null`, `skip = CANT_READ`.
- Batches of up to 25 files; covers only for the first track of each new album and when a track's
  embedded cover changed.

## Play

- Android: `MediaItem.fromUri(buildDocumentUriUsingTree(tree, fileRef))` with `MediaMetadata` (title,
  artist, album, track number, `artworkUri` = kept cover); media button preferences previous/next
  for music. Source errors → `setAccess` after a check.
- iOS: `AVQueuePlayer` with the current and next track; folder scope held while its tracks are
  queued; remote next/previous on, skip ±15/30 off for music; `MPMediaItemArtwork` from the kept cover.

## Never

- Copy, move, rename, change or delete a user's file (FR-043).
- Log, report or export file names, paths, references, bookmarks or tag text (FR-050).
- Request broad storage, media-library or photo permissions.
