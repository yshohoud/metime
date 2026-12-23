# Data model: Music albums from local folders

Library schema 5 → 6 (`5.sqm`), additive. Names follow the existing tables (feature 005's
`feed_show`/`feed_episode`). Enumerated columns are plain TEXT without CHECK, as elsewhere, so values
a newer version writes survive (mapped to Unknown).

## content_item (existing): new kind

- `kind = 'album'`, `source = 'your_files'`, `url` NULL, `local_ref = 'album:' || music_album.album_key`
  (the existing unique index keeps one live item per album).
- `title`: the album title from tags, or "" never: when the tag is missing the core stores the
  placeholder marker in `music_album.title_missing` and `title` holds a fixed internal value
  (`Unknown album`) only to satisfy the column's CHECK; the apps show their localised placeholder.
- `thumbnail_url`: the kept cover (`KeptPictures` path form, as other kept pictures).
- `duration_seconds`: sum of playable tracks. `state`: `unplayed` → `in_progress` (first track
  engaged, `ListeningRules.ENGAGED_MILLIS`) → `finished` only by the user (FR-032).
- `availability`: `available`, or `unavailable` when none of the album's folders can be reached.
- `metadata` (JSON, unknown keys kept): `picture_kept` (a cover is in `pictures/<id>.jpg`);
  `cover_side` (the kept cover's long side in pixels before it was reduced, 0 when unknown;
  1200 or 500 for a cover found online, the size the Cover Art Archive sent); `cover_lookup`
  (`"found"` or `"none"`: the cover was looked up online, research R14); `cover_lookup_v` (the
  matching rules' version a `"none"` was recorded by; none means older, looked up again when
  `MUSIC_COVER_MATCHER_VERSION` rises; cleared with `"none"` when the folder is picked again);
  `cover_attempts` (runs in a row in which the Internet Archive failed to serve the picture, 5xx;
  `"none"` after 3); `cover_found_at`
  (when the cover was found online, ms: the card's picture version, so a replaced picture is
  loaded again; also set when an artist's photo is stored); `artist_photo_v` (the matching rules'
  version the artist's photo was looked up by, research R15); `artist_photo_attempts` (runs in which
  Wikimedia failed to serve it); `artist_photo_author`, `artist_photo_license` and
  `artist_photo_page` (its credit, only while the kept picture is the artist's photo; all removed
  when a cover replaces it). No schema change: the existing `metadata` column holds them.

## music_folder (new)

| Column | Type | Notes |
|---|---|---|
| id | TEXT PK | |
| platform_ref | TEXT NOT NULL UNIQUE | Android tree URI; iOS bookmark (base64). Never logged or exported. |
| display_name | TEXT | The folder's name, for the "choose it again" prompt and export only; never an album or track name. |
| access | TEXT NOT NULL DEFAULT 'ok' | `ok`, `unreachable`, `revoked` |
| last_scan_started_at | INTEGER | |
| last_scan_finished_at | INTEGER | |
| created_at, updated_at | INTEGER NOT NULL | |

## music_album (new)

| Column | Type | Notes |
|---|---|---|
| item_id | TEXT PK → content_item(id) ON DELETE CASCADE | |
| album_key | TEXT NOT NULL UNIQUE | Normalised album + album artist (R2); for untagged albums `'untagged:' || folder id || ':' || parent ref`. |
| title_missing | INTEGER NOT NULL DEFAULT 0 | 1: show "Unknown album". |
| artist | TEXT | NULL with `artist_kind` saying which placeholder. |
| artist_kind | TEXT NOT NULL DEFAULT 'tag' | `tag`, `various`, `unknown` |
| release_date | TEXT | ISO 8601 at its precision: `1987`, `2005-01`, `2005-01-25`. |
| genre | TEXT | |
| track_count | INTEGER NOT NULL DEFAULT 0 | Playable tracks. |
| skipped_unplayable | INTEGER NOT NULL DEFAULT 0 | |
| skipped_unreadable | INTEGER NOT NULL DEFAULT 0 | |
| resume_track_id | TEXT | The track "Continue" resumes; cleared when the last playable track ends, so Play starts again from track 1. |
| created_at, updated_at | INTEGER NOT NULL | |
| emptied_at | INTEGER | Set when MeTime put the album away because its files went and it had history (listened to, a note, a playlist entry); the album comes back when its files do. |

## music_removed_album (new)

| Column | Type | Notes |
|---|---|---|
| album_key | TEXT PK | An album deleted from the Library, written by the `music_album_removed` trigger, so a rescan doesn't add it again (US3). MeTime clears the mark when it removes an emptied album itself; picking an already-added folder again clears every mark. |
| removed_at | INTEGER NOT NULL | |

## music_track (new)

| Column | Type | Notes |
|---|---|---|
| id | TEXT PK | |
| album_id | TEXT NOT NULL → music_album(item_id) ON DELETE CASCADE | |
| folder_id | TEXT NOT NULL → music_folder(id) | |
| file_ref | TEXT NOT NULL | Android document id; iOS path relative to the folder. Opaque to the core. |
| sort_path | TEXT NOT NULL | Relative path, only to order untagged tracks (R2). Never shown, logged or exported. |
| file_size | INTEGER NOT NULL | |
| file_modified_at | INTEGER NOT NULL | -1 after a failed read: the old tags are kept and the file is read again next scan. |
| title | TEXT | NULL: placeholder ("Track N" / "Untitled track"). ≤ 500 chars. |
| artist | TEXT | |
| album_title, album_artist, release_date, genre | TEXT | The file's own tags, cleaned (research R8), kept so a folder is regrouped without re-reading unchanged files (research R3). |
| dir_ref | TEXT NOT NULL | The folder the file sits in, relative to the picked folder; grouping only (research R2), never shown, logged or exported. |
| disc_number | INTEGER | 1–99 |
| track_number | INTEGER | 1–999 |
| duration_seconds | INTEGER | |
| playable | INTEGER NOT NULL DEFAULT 1 | 0: listed in skipped counts only. |
| skip_reason | TEXT | `cant_play_here`, `cant_read` |
| state | TEXT NOT NULL DEFAULT 'unplayed' | `unplayed`, `in_progress`, `finished` (by the user only) |
| progress_seconds | INTEGER NOT NULL DEFAULT 0 | Back to 0 when played to its end. |
| last_played_at | INTEGER | |
| created_at, updated_at | INTEGER NOT NULL | |

Indexes: `UNIQUE (folder_id, file_ref)`; `(album_id, disc_number, track_number, sort_path)` for the
album's order; `(folder_id, dir_ref)` for regrouping a subfolder.

## engagement_event (existing): new column

- `track_id TEXT REFERENCES music_track (id) ON DELETE SET NULL`, with a partial index, as
  `episode_id`. Events keep `item_id` = the album, so Insights count albums.

## playlist_entry (unchanged)

- An album is added by `item_id` (FR-035); the playlist plays its tracks in order (`PlaylistQueue`
  expands an album entry into its playable tracks).

## Migration 5 → 6 (`5.sqm`)

- CREATE the three tables and indexes; `ALTER TABLE engagement_event ADD COLUMN track_id`.
- Backup first (existing `LibraryMigrator`); `MigrationFixturesTest` migrates v1–v5 fixtures;
  `./gradlew :shared:generateFixtures` adds `library-v6.db` with an album, tracks and an event.

## Domain types (core, `app.metime.core.music`)

- `MusicFolder(id, displayName, access)`, `Album(itemId, title?, artist?, artistKind, releaseDate?,
  genre?, coverPath?, trackCount, lengthSeconds, skipped, state, availability, resumeTrackId?)`,
  `Track(id, albumId, title?, artist?, disc?, number?, durationSeconds?, state, progressSeconds,
  playable)`, `NamePlaceholder` (`UNKNOWN_ALBUM`, `UNKNOWN_ARTIST`, `VARIOUS_ARTISTS`,
  `TRACK_NUMBER`, `UNTITLED_TRACK`). Every `toString()` omits titles, names and references.

## State transitions

- **Album availability**: `available` ⇄ `unavailable` as its folders' `access` changes (all
  unreachable or revoked → unavailable).
- **Folder access**: `ok` → `unreachable` (card out) → `ok` (back); `ok` → `revoked` → `ok` (picked
  again: same tree or a bookmark resolving to the same folder; tracks matched by `file_ref`).
- **Track**: `unplayed` → `in_progress` (engaged) → stays `in_progress` when played to the end
  (progress → 0); `finished` only by "Mark as finished"; "Mark as not finished" → `in_progress` if it
  has history, else `unplayed`.
- **Album state**: as content_item above; the user's mark on the album is independent of tracks.

## Validation (core, before any write)

- Text cleaned per research R8; numbers in range; dates parsed to ISO forms or dropped; file sizes
  ≥ 0; a batch for a folder that's been removed is ignored.
