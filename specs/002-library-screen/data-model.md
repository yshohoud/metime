# Data model: Library screen, first iteration

This feature **reads** the library defined in feature 001's
[data model](../001-app-core-settings/data-model.md). It adds **no tables, columns or indexes**,
so there is no schema change, no migration and no new fixture database.

## What the Library reads

| Table | Columns used | How |
|-------|--------------|-----|
| `content_item` | `id`, `kind`, `source`, `title`, `thumbnail_url`, `duration_seconds`, `state`, `progress_seconds`, `availability`, `metadata` (`word_count` only), `saved_at` | Keyset pages on `(saved_at DESC, id DESC)` (research.md R1), served by the existing `saved_at DESC` index |
| `note` | `item_id` | `EXISTS` per item for the notes indicator, served by `note(item_id, created_at)` |

`url` and `local_ref` are never read by the Library: nothing about a file's location is shown
(FR-019).

New SQLDelight queries (read only): `feedFirstPage(limit)`, `feedPageAfter(savedAt, id, limit)`,
`feedCount()`. Adding queries isn't a schema change (`verifySqlDelightMigration` stays green).

## Display model (shared core, not stored)

### `FeedItem`

| Field | Type | Rules |
|-------|------|-------|
| `id` | UUID string | `content_item.id` |
| `title` | string | Stored title; never empty (feature 001 validation) |
| `kind` | `ItemKind` | Known kinds, or `Unknown(raw)` for kinds from newer versions (spec edge case) |
| `source` | `SourceInfo` | `SourceCatalog` lookup (research.md R7) |
| `pictureAddress` | string or null | `thumbnail_url` when it's `http`/`https` (or `metime-sample:` in debug builds); otherwise null, and the card shows its kind's placeholder |
| `length` | `ItemLength` or null | `Duration(seconds)` for media, `ReadingTime(minutes)` from `metadata.word_count` for articles and links (225 wpm, min 1), null when unknown or invalid (negative or > 100 h) |
| `progress` | `Progress` | `None` (unplayed), `Partial(fraction or null)` (in progress; fraction clamped to 0–1, null when the length is unknown), `Finished` |
| `savedAt` | instant | `content_item.saved_at` |
| `savedAgo` | `SavedAgo` | `JustNow`, `Minutes(n)`, `Hours(n)`, `Days(n)` below 7 days, else `Date(instant)`; computed against the core's clock |
| `hasNotes` | boolean | At least one note |
| `availability` | `Available` / `Unavailable(reason)` | Reason from the kind: `FileMissing` (`local_media`) or `RemovedAtSource` (others) |

### `SourceInfo`

| Field | Type | Rules |
|-------|------|-------|
| `key` | string | The stored `source` value |
| `icon` | `SourceIcon` | `YOUTUBE`, `TIKTOK`, `INSTAGRAM`, `FACEBOOK`, `X`, `THREADS`, `SPOTIFY`, `PODCAST`, `RSS`, `WEB`, `YOUR_FILES`, or a generic kind icon: `GENERIC_VIDEO`, `GENERIC_PODCAST`, `GENERIC_LINK`, `GENERIC_FILE`, `GENERIC` |
| `isKnown` | boolean | False when the generic icon was used |

Display names ("YouTube", "Your files", …) are localised in each app, keyed by `icon`.

### `FeedCursor`

`(savedAt, id)` of the last item of a page; opaque to the apps.

### `CardColors` cache entry

| Field | Type | Rules |
|-------|------|-------|
| key | SHA-256 of the picture address | File name in `cache/palettes/` |
| `palettes` | `ContentPalettes` (feature 001) | Light and dark; every pair ≥ 4.5:1 |

Stored as small JSON files under `<root>/cache/palettes/`; in memory as a 500-entry LRU.

## Files

| Location | What | Rules |
|----------|------|-------|
| `<root>/cache/images/` | Picture disk cache (Coil on Android, Nuke on iOS) | ≤ 100 MB, LRU; in `cache/`, so excluded from backups and phone transfer, counted by Storage, cleared by Erase (feature 001) |
| `<root>/cache/palettes/` | Card colours per picture | Tiny files; same rules as above; regenerated if missing or unreadable |

`AppStorageLocations` gains `imageCacheDir` and `paletteCacheDir` (both under `cacheDir`), so the
apps never build these paths themselves (Constitution VIII).
