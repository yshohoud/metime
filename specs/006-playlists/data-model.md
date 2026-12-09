# Data Model: Playlists

Library schema 3 → 4 (`shared/src/commonMain/sqldelight/app/metime/db/3.sqm`). Builds on the
`playlist` tables feature 001 created (research R1). Field rules come from the spec (FR-001,
FR-011, FR-013, FR-040) and are enforced in the core (`PlaylistRules`) as well as by CHECKs.

## playlist (changed)

| Field | Type | Rules |
|-------|------|-------|
| `id` | TEXT, PK | UUID. |
| `name` | TEXT | 1–100 characters after trimming (CHECK, as today); unique among live playlists ignoring case (core rule, FR-001). |
| `sort_index` | INTEGER | Kept for the export's `sortIndex`; set to creation order. Lists sort by `updated_at` (spec Assumptions). |
| `created_at`, `updated_at` | INTEGER (ms) | `updated_at` changes on rename, add, remove and reorder (FR-002 order). |
| `deleted_at` | INTEGER, nullable | **New.** Set by Delete; cleared by Undo; purged a day later (R4). |
| `resume_entry_id` | TEXT, nullable | **New.** The entry the play-through was on when it last stopped (R6). Not a foreign key: a removed entry just means "start from the first unfinished". |
| `play_from_start` | INTEGER 0/1 | **New.** The last play-through was "Play from the beginning" (finished entries included). |

Indexes: `playlist_live_updated (updated_at DESC) WHERE deleted_at IS NULL`.

## playlist_entry (rebuilt)

| Field | Type | Rules |
|-------|------|-------|
| `id` | TEXT, PK | **New.** UUID. |
| `playlist_id` | TEXT | → `playlist (id) ON DELETE CASCADE`. |
| `item_id` | TEXT, nullable | → `content_item (id) ON DELETE CASCADE`. |
| `episode_id` | TEXT, nullable | **New.** → `feed_episode (id) ON DELETE CASCADE`. |
| `position` | INTEGER ≥ 0 | Dense 0..n−1 within a playlist, kept by the repository in one transaction per change (invariant test). No UNIQUE constraint (R1). |
| `added_at` | INTEGER (ms) | When it was added. |

Constraints:

- `CHECK ((item_id IS NULL) <> (episode_id IS NULL))`: exactly one target.
- `UNIQUE (playlist_id, item_id)` and `UNIQUE (playlist_id, episode_id)`: at most once per
  playlist (FR-011; NULLs don't collide in SQLite).
- Index `(playlist_id, position)`; indexes on `item_id` and `episode_id` for "which playlists hold
  this" (the add choice's marks, FR-010) and cascades.

At most 5,000 entries per playlist (FR-013), checked in the core before inserting.

**Migration 3 → 4**: create `playlist_entry_new`, copy `(uuid, playlist_id, item_id, NULL,
position, added_at)` from the old table, drop it, rename; add the three `playlist` columns. Backup
first, as every migration (001). `library-v3.db` must migrate with every row kept
(`MigrationFixturesTest`); a `library-v4.db` fixture is generated for the next change (CLAUDE.md
rule).

## Visibility (queries)

An entry is **visible** when its playlist is live and its target is live:

- `item_id`: the `content_item` has `deleted_at IS NULL`.
- `episode_id`: the episode's show (`feed_episode.show_id` → `content_item.id`) has
  `deleted_at IS NULL`.

Hidden entries are kept, so undoing a Library delete restores them in place (FR-032, R4). Counts,
totals, "n of m" and the first picture use visible entries only. Positions stay dense over all
rows, so a hidden entry keeps its place.

## Domain (core)

- **Playlist**: `id`, `name`, `entryCount`, `totalSeconds?` (null unless every visible entry's
  length is known, FR-002), `picture?` (first visible entry's), `updatedAt`, `hasResumePlace`,
  `allFinished`.
- **PlaylistEntry**: `id`, `position`, `target` = `Item(FeedItem)` | `Episode(Episode, showTitle)`,
  `isFinished`, `playsAs` = `LISTEN | WATCH | OPEN_AND_WAIT | UNAVAILABLE` (research R2).
- **RemovedEntry**: token from a removal for Undo: `playlistId`, `target`, `position`, `addedAt`.
- **PlayThrough** (state of `PlaylistPlayback`): `playlistId`, `playlistName`, `entryId`,
  `index`, `count` (visible, playable or not), `fromBeginning`, `step` = `Listen(episodeId)` |
  `Watch(itemId)` | `OpenAndWait(target)` | `WaitingInBackground(target)` | `Ended`, and
  `handedOff` (the current entry went to its source's app; waiting for Next).

## State transitions

```text
Playlist:   live ──Delete──► deleted ──Undo (within offer)──► live
                               └──1 day later at start-up──► purged (entries cascade)

Entry:      visible ──Remove──► gone (RemovedEntry token) ──Undo──► visible at same position
            visible ──Library item / show deleted──► hidden ──Undo delete──► visible

PlayThrough: idle ──play()──► playing(entry)
             playing ──itemEnded / next()──► playing(next unfinished*) | ended
             playing ──previous(pos ≤ 5 s)──► playing(entry before) ; (pos > 5 s) restart entry
             playing ──next step is Watch/OpenAndWait and MeTime is in the background──► waiting
             playing ──item opened in its source's app (handedOff)──► waiting for Next in MeTime
             waiting ──user returns and plays──► playing
             playing ──something else plays / playlist deleted / stop()──► idle (place kept)
             * finished entries are skipped unless fromBeginning
```

## Inbox entry (changed)

`CaptureInbox.Entry` gains an optional `playlistIds: List<String>`: playlists chosen on the share
confirmation while the share was queued (R8). Applied when the entry is drained; unknown or
deleted playlists are ignored. Entry version `v` stays 1 (readers ignore unknown fields).

## Export (additive)

`playlists[]` items gain `entries: [{ "itemId": UUID } | { "episodeId": UUID }]` in order;
`itemIds` stays (Library items only, in order). Deleted playlists aren't exported
(`docs/export-format.md`, R10).
