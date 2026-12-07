# Data Model: App Core & Settings Screen

**Feature**: [spec.md](./spec.md) | **Plan**: [plan.md](./plan.md) | **Date**: 2026-11-28

The on-device library is one SQLite database owned by the shared core (see
[research.md R3](./research.md#r3-local-database-and-migrations)). This feature creates the full
schema so later features (saving, playlists, notes, insights, local folders, downloads, sync) can
use it without reshaping it. Only `setting` is read and written by screens in this feature. The
other tables are exercised through export, erase, migration and performance tests.

## Conventions

- **IDs**: random UUIDs (v4) stored as lowercase text, so records stay unique across devices when
  sync arrives.
- **Timestamps**: UTC milliseconds since the Unix epoch (`INTEGER`). Every mutable row has
  `created_at` and `updated_at`.
- **Enumerations**: stored as lowercase text. Unknown values read from the database are kept and
  shown as generic items rather than causing a failure (forward compatibility with newer
  versions).
- **Extensible details**: source-specific data lives in a `metadata` JSON text column, so adding a
  source never changes the schema (FR-011, Source support constraint).
- **Foreign keys** are enforced (`PRAGMA foreign_keys = ON`).
- **Schema version**: stored in a `library_meta` table (`key = 'schema_version'`), not SQLite's
  `user_version`, because the Android and iOS SQLite drivers manage `user_version` themselves.
  This feature ships **schema version 1**.

## Entity relationships

```text
content_item 1 ──< note
content_item 1 ──< engagement_event
content_item 1 ──< playlist_entry >── 1 playlist
setting (standalone key-value)
```

## Tables

### `content_item`

Anything saved or added to the library.

| Column | Type | Rules |
|--------|------|-------|
| `id` | TEXT PK | UUID |
| `kind` | TEXT NOT NULL | `video`, `podcast_episode`, `article`, `link`, `local_media`; later `show` (feature 005) and `playlist` (a YouTube playlist, keyed `youtube:playlist:<list id>`) |
| `source` | TEXT NOT NULL | Source key, e.g. `youtube`, `tiktok`, `facebook`, `spotify`, `podcast`, `rss`, `web`, `local_folder`, `unknown` |
| `url` | TEXT NULL | Required unless `kind = local_media`. Validated as an absolute `http`/`https` URL (Constitution X) |
| `local_ref` | TEXT NULL | Required when `kind = local_media`: an opaque platform reference (iOS bookmark data in base64, Android content URI). Never uploaded and never exported, because it can reveal file names and locations (Constitution III, FR-020) |
| `title` | TEXT NOT NULL | 1–500 characters; falls back to the URL or file name if no metadata yet |
| `thumbnail_url` | TEXT NULL | Remote or local image reference |
| `duration_seconds` | INTEGER NULL | ≥ 0 |
| `state` | TEXT NOT NULL DEFAULT `unplayed` | `unplayed`, `in_progress`, `finished` |
| `progress_seconds` | INTEGER NOT NULL DEFAULT 0 | 0 ≤ value ≤ `duration_seconds` when that is known |
| `availability` | TEXT NOT NULL DEFAULT `available` | `available`, `unavailable` (e.g. a missing local file: Constitution XI) |
| `enrichment_status` | TEXT NOT NULL DEFAULT `pending` | `pending`, `done`, `failed` (Constitution II: save first, then enrich) |
| `metadata` | TEXT NOT NULL DEFAULT `{}` | JSON object of source-specific details |
| `saved_at` | INTEGER NOT NULL | When the user saved or added it |
| `created_at` / `updated_at` | INTEGER NOT NULL | |

**Indexes**: `(saved_at DESC)` for the library list, `(kind)`, `(source)`, `(state)`, a unique
index on `url` where not null (prevents duplicate saves; the capture feature decides how to
surface duplicates), and a unique index on `local_ref` where not null.

**State transitions** (`state`): `unplayed → in_progress → finished`. `finished → in_progress`
when the user replays. Any state can be reset to `unplayed`. Transitions are driven by later
features (playback); this feature only stores and exports the value.

### `note`

A user's note on an item (README: "write notes on any item in your library").

| Column | Type | Rules |
|--------|------|-------|
| `id` | TEXT PK | UUID |
| `item_id` | TEXT NOT NULL FK → `content_item.id` ON DELETE CASCADE | |
| `body` | TEXT NOT NULL | 1–20,000 characters, plain text |
| `created_at` / `updated_at` | INTEGER NOT NULL | |

**Index**: `(item_id, created_at)`.

A separate table (rather than one column on the item) allows several dated notes per item
without a later migration. The notes feature decides whether the UI shows one note or several.

### `playlist`

| Column | Type | Rules |
|--------|------|-------|
| `id` | TEXT PK | UUID |
| `name` | TEXT NOT NULL | 1–100 characters after trimming |
| `sort_index` | INTEGER NOT NULL | Order in the Playlists list |
| `created_at` / `updated_at` | INTEGER NOT NULL | |

### `playlist_entry`

| Column | Type | Rules |
|--------|------|-------|
| `playlist_id` | TEXT NOT NULL FK → `playlist.id` ON DELETE CASCADE | |
| `item_id` | TEXT NOT NULL FK → `content_item.id` ON DELETE CASCADE | |
| `position` | INTEGER NOT NULL | 0-based, unique within a playlist |
| `added_at` | INTEGER NOT NULL | |

**Primary key**: `(playlist_id, item_id)`, so an item appears in a playlist at most once.
**Unique**: `(playlist_id, position)`.

### `engagement_event`

A record of what the user did with an item, used by Insights (Constitution VI).

| Column | Type | Rules |
|--------|------|-------|
| `id` | TEXT PK | UUID |
| `item_id` | TEXT NOT NULL FK → `content_item.id` ON DELETE CASCADE | |
| `type` | TEXT NOT NULL | `saved`, `opened`, `finished`, `time_spent` |
| `occurred_at` | INTEGER NOT NULL | |
| `duration_seconds` | INTEGER NULL | Required for `time_spent`, ≥ 0 |
| `is_estimated` | INTEGER NOT NULL DEFAULT 0 | 1 when the duration is estimated rather than measured (Constitution VI) |
| `created_at` | INTEGER NOT NULL | |

**Indexes**: `(item_id, occurred_at)`, `(occurred_at)`.

Users can edit and delete events (Constitution VI) through a later Insights feature; deleting an
item deletes its events.

### `setting`

The user's choices, stored as typed key–value pairs (see
[research.md R5](./research.md#r5-settings-storage)).

| Column | Type | Rules |
|--------|------|-------|
| `key` | TEXT PK | Dotted name from the registry below |
| `value` | TEXT NOT NULL | JSON value matching the key's type |
| `updated_at` | INTEGER NOT NULL | |

A key with no row uses its default. Unknown keys (written by a newer version) are kept and
exported unchanged.

**Settings registry (this feature)**:

| Key | Type | Default | Notes |
|-----|------|---------|-------|
| `privacy.crash_reports` | object `{ "enabled": bool, "consented_at": int? }` | `{ "enabled": false }` | `consented_at` is set when the user confirms the disclosure |
| `privacy.usage_diagnostics` | object `{ "enabled": bool, "consented_at": int? }` | `{ "enabled": false }` | Same as above |
| `nav.last_area` | object `{ "area": "library" \| "playlists" \| "insights" \| "settings", "at": int }` | none | `at` is updated when the area changes and whenever the app goes to the background, so it records when the user last left the app. Restored only if `at` is less than 24 hours old (FR-006) |

Later features add their own keys (playback preference, cloud topic classification, downloads,
folders, account) with defaults that keep any data-sharing option off.

## Files outside the database

All of these are in app-owned storage (on iOS, the App Group container), and all are removed by
Erase.

| Path (relative to app storage) | Purpose | Lifetime |
|--------------------------------|---------|----------|
| `library.db` (+ `-wal`, `-shm`) | The library | Permanent |
| `backups/library-backup-v{N}.db` | Copy taken before migrating from version N | Deleted after the next successful launch |
| `quarantine/library-{timestamp}.db` | Unreadable library kept after automatic recovery | Until the user erases all data |
| `cache/exports/*.tmp` | Export being written | Deleted on completion or next launch |
| `cache/` | Thumbnails and other caches | Can be cleared at any time |
| `downloads/` | Downloaded media (later feature) | Until removed by the user |
| `erase-pending` | Marker for an erase in progress | Deleted when the erase completes |
| `diagnostics/install-id` | Random ID sent with opted-in diagnostics | Created on opt-in, deleted on opt-out or erase |

## Startup states

The shared core reports one of these states to the UI when the app launches:

```text
                ┌── erase-pending marker? ── yes → finish erase ──┐
launch ─────────┤                                                 ▼
                └── no ───────────────────────────────────→ open library
                                                                  │
                     integrity check fails ← ────────────────────┤
                     → quarantine → repair into new library        │
                       (progress shown) → LibraryRecovered(report) │
                     migration fails → restore backup → MigrationFailed
                     free space < 50 MB → ReadyLowStorage          │
                     otherwise → Ready ◄──────────────────────────┘
```

| State | UI behavior |
|-------|-------------|
| `Ready` | Show the restored area |
| `ReadyLowStorage` | Show the area plus a non-blocking banner that saving may fail |
| `MigrationFailed` | Show a message that the library couldn't be updated and the previous data is safe. The library isn't shown, and the user can export the previous data from the backup (best-effort salvage export) or contact support. Nothing is overwritten, so a fixed release can retry the migration |
| `LibraryRecovered` | Show the recovered library with a message: the library was damaged and repaired, how many items, playlists and notes were recovered and skipped (from the `RecoveryReport`), that some data may be missing, and that the damaged copy was kept. Actions: "Export what can be read" and "Contact support". If nothing was recovered, the message says the library was started fresh |
| *(while repairing)* | A progress screen ("Repairing your library…") with the share of rows processed, shown only while repair runs (at most 30 seconds, research.md R4) |
