# Data model: Save from other apps, and delete items

**Feature**: [spec.md](./spec.md) | **Plan**: [plan.md](./plan.md) | **Research**: [research.md](./research.md)

Builds on feature 001's model (`specs/001-app-core-settings/data-model.md`). Library schema
version **1 → 2** (research R9). Field rules below are added to `Validation` and
`ValidationTest` in the same change (invariant 4).

## `content_item` (changed)

New columns:

| Column | Type | Rules |
|--------|------|-------|
| `deleted_at` | INTEGER NULL | When the user deleted the item; `NULL` = live. Set by Delete, cleared by Undo. A marked item is hidden from the Library, item counts and the export's items, still counted by Insights (FR-030–FR-037) |
| `identity_key` | TEXT NULL | What makes two links the same item (research R4), e.g. `youtube:dQw4w9WgXcQ`, else the normalised link. ≤ 2,100 characters. `NULL` only for `local_media` |
| `shared_text` | TEXT NULL | Text that came with the share besides the link (FR-003). Plain text, ≤ 10,000 characters. Never sent off the device, never logged |
| `shared_from_app` | TEXT NULL | Sharing app key (research R8): a known key (`youtube`, `chrome`, …) or `android:<package>`. ≤ 200 characters. `NULL` for items not saved by sharing |
| `shared_from_basis` | TEXT NULL | `reported`, `inferred` or `unknown` (plain text, newer values survive, invariant 5). Set together with `shared_from_app` |
| `visibility` | TEXT NULL | Schema v5 (2026-12-10): `public` (its page shows it signed out) or `private` (its page asks to log in); plain text, newer values survive. `NULL` = not known. Set by the details lookup, Facebook only so far; the latest answer wins |
| `embeddable` | INTEGER NULL | Schema v5 (2026-12-10): 1 when the source's embed player shows the item signed out, 0 when it shows only a notice instead. `NULL` = not known. Facebook only so far; for deciding how to open an item |

Changed rules:

- `url` is no longer unique by itself (a deleted item keeps its link, and the same link can be
  saved again). Duplicates are prevented by `identity_key` instead.
- `url` holds the normalised link as shared (tracking parameters removed, wrappers unwrapped). The
  details lookup never changes it (FR-018).
- `thumbnail_url` keeps the picture's web address (when it has one) for reference; a kept picture
  is recorded in `metadata.picture_kept = true` and the Library's picture loader reads
  `<root>/pictures/<itemId>.jpg` from disk first (no request). Kept pictures are never replaced by
  a later lookup step; retries only fill a missing picture.
- A `details_lookup` row with `purpose = keep_picture` queues the one-time picture download
  after a details lookup finds a picture address, and retries it on failure. Items from before
  this feature have no such row: their picture is kept when their card is first shown (FR-015b).
- `metadata` gains optional keys written by the lookup (snake_case, like feature 002's `word_count`):
  `picture_step` (1–4, which step gave the picture), `picture_kept` (true once the picture is in
  `pictures/`), `word_count` (int, feature 002's key), `author` (text),
  `site_name` (text), `finalUrl` is **not** stored (only its identity key is used).
- `enrichment_status` keeps its values: `pending` (lookup queued or retrying), `done`, `failed`.

Indexes:

```sql
DROP INDEX content_item_url_unique;
CREATE UNIQUE INDEX content_item_identity_live
    ON content_item (identity_key) WHERE deleted_at IS NULL AND identity_key IS NOT NULL;
CREATE INDEX content_item_deleted_at ON content_item (deleted_at) WHERE deleted_at IS NOT NULL;
```

Feed queries (feature 002) add `WHERE deleted_at IS NULL`; `content_item_saved_at` still serves
them because deleted items are few.

**States**:

```text
            share (new)                          Delete
  (none) ─────────────────> live ───────────────────────> marked deleted
                             ▲  │ share again (bump)            │
                             │  └──────┐                         │ Undo
                             └─────────┘ <───────────────────────┘
  marked deleted ──(Insights feature, after aggregation; TODO)──> removed
  any ──(Erase all data)──> removed
```

Sharing a deleted item's link creates a **new** live item; the marked one stays as it is.

## `details_lookup` (new)

One row per item and purpose whose lookup is queued or being retried (research R6, R7).

| Column | Type | Rules |
|--------|------|-------|
| `item_id` | TEXT NOT NULL FK → `content_item.id` ON DELETE CASCADE | Primary key with `purpose` |
| `purpose` | TEXT NOT NULL | `details` (find title, picture address, length, word count) or `keep_picture` (download and keep the found picture). Plain text; unknown values from a newer version are kept and skipped (invariant 5) |
| `attempts` | INTEGER NOT NULL DEFAULT 0 | 0–6 |
| `next_attempt_at` | INTEGER NOT NULL | When it's next due (epoch ms) |
| `last_outcome` | TEXT NULL | `timeout`, `network`, `server`, `rate_limited`, `blocked_redirect`, `too_large`, `unusable` (plain text; never a URL or message from the site) |
| `created_at` / `updated_at` | INTEGER NOT NULL | |

Primary key `(item_id, purpose)`; index `(next_attempt_at)`. A row is deleted when its lookup
ends (`done` or `failed`), and when the item is marked deleted (the lookup is cancelled); Undo
re-creates it, due now, if the item's details or picture were still pending (FR-029).

## `engagement_event` (unchanged schema)

- Each share records a `saved` event (a repeat share records another; spec clarification). The
  event's `id` is the inbox entry's UUID, which makes applying an inbox entry idempotent
  (research R1).
- The `ON DELETE CASCADE` stays: rows are only physically removed by a duplicate merge (whose
  events are moved first, research R5) or by Erase, so history is never lost by Delete.

## `note`, `playlist_entry` (unchanged)

Kept when an item is marked deleted (spec: deleted items stay complete). Screens that show them
later hide entries whose item is marked deleted.

## Files outside the database

| Path | What | Backup | Erase |
|------|------|--------|-------|
| `<root>/inbox/<uuid>.json` | Shares not yet applied to the library (research R1). Usually empty | **Included** (it's user data waiting to be saved; invariant 19 gains this entry) | Deleted |
| `<root>/inbox/<uuid>.img` | The sharing app's preview picture for that share, until applied | Included | Deleted |
| `<root>/pictures/<itemId>.jpg` | Every item's picture, kept as item data (FR-015a, FR-015b): the sharing app's preview or the picture found by the lookup, from any source. Downloaded once, ≤ 1,280 px on the long side, re-encoded as JPEG (about 50–150 KB each), counted in Storage. `cache/images` (feature 002) now only serves pictures not kept yet | **Included** in iOS backup and in phone transfer on both platforms; **left out of Android cloud backup** (25 MB per-app limit). A kept picture missing after a restore is fetched again from `thumbnail_url` and kept again | Deleted |

Inbox entry (JSON, version 1):

```json
{
  "v": 1,
  "id": "0b8f…",                       // UUID, becomes the saved event id
  "receivedAt": 1764500000000,
  "url": "https://youtu.be/…",         // the platform's separate URL field, if any
  "text": "Watch this: https://…",     // shared text, if any (≤ 10,000 chars)
  "subject": "Page title",             // shared subject/title, if any
  "reportedApp": "com.google.android.youtube",  // Android only, if reported
  "previewTitle": "…",                 // from the sharing app, if any
  "previewImage": "<uuid>.img"         // file next to the entry, if the sharing app gave a picture
}
```

Unknown fields are ignored; an unreadable entry is moved to `quarantine/inbox/` and reported
(invariant 6), never deleted.

## Domain types (core)

| Type | Fields / values |
|------|-----------------|
| `SharePayload` | `url?`, `text?`, `subject?`, `reportedApp?`, `preview?` (`title?`, `image?`) |
| `ParsedLink` | `url` (normalised), `readableTitle`, `sharedText?` |
| `Recognition` | `source`, `kind`, `identityKey` |
| `SharingApp` | `key?`, `basis: Reported / Inferred / Unknown` |
| `CaptureOutcome` | `Saved(itemId)`, `AlreadySaved(itemId)`, `Queued` (in the inbox, applied later), `NoLink`, `UnsupportedLink(reason)`, `Failed(reason: OutOfSpace / StorageError)` |
| `ItemDetails` | `title?`, `pictureUrl?`, `durationSeconds?`, `wordCount?`, `kind?` (article upgrade), `author?`, `siteName?`, `resolvedIdentityKey?` |
| `LookupResult` | `Found(details)`, `NothingUsable`, `Retry(outcome)`, `Gone` (404/410) |

## Export (format stays version 1, additive)

`docs/export-format.md` gains:

- Items: exclude items marked as deleted; live items gain `sharedText`, `sharedFromApp`,
  `sharedFromBasis` (readers ignore unknown fields).
- New top-level `deletedItemHistory`: for each item marked as deleted, `{ id, kind, source,
  durationSeconds, deletedAt, events: [...] }` with no title, link, picture, shared text or notes
  (FR-036).
