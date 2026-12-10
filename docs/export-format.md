# MeTime library export format

Settings → Your data → **Export library** writes your whole library to one JSON file named
`MeTime-Export-YYYY-MM-DD.json` (FR-020). This page describes every field so the file can be read
by people and by other software. The machine-readable definition is the JSON Schema in
[`specs/001-app-core-settings/contracts/library-export.schema.json`](../specs/001-app-core-settings/contracts/library-export.schema.json)
(JSON Schema 2020-12); every export MeTime writes validates against it (tested by
`ExportSchemaContractTest`).

## Versioning

- `formatVersion` is **1**. It changes only for a *breaking* change: a field removed, renamed or
  given a different meaning.
- New fields can be added in any version. **Readers must ignore fields they don't know**, so
  newer files stay readable by older tools.
- Kinds, states and event types are open lists: a newer MeTime may write values not listed here.
  Treat unknown values as "other", don't reject the file.

## What's included, and what isn't

Included: every saved item with its notes, playlists in order, engagement history, and settings.
Items you deleted aren't included as items; their history is, without anything that identifies
them (`deletedItemHistory`, below), so viewing and listening totals stay complete.

Not included (FR-020, Constitution III):

- Downloaded media files and files from your own folders.
- For items from your own folders (`kind: "local_media"`): the file, its name, its location and
  any platform reference to it. Only the title, details and notes are exported, because you may
  upload the export anywhere.

## Top level

| Field | Type | Meaning |
|-------|------|---------|
| `format` | `"metime-library-export"` | Identifies the file. |
| `formatVersion` | `1` | Format version (see above). |
| `exportedAt` | date-time | When the export was made, UTC, ISO 8601. |
| `app.version` | string | MeTime version and build, e.g. `"1.0.0 (42)"`. |
| `app.platform` | `"ios"` or `"android"` | Where it was exported. |
| `app.schemaVersion` | integer ≥ 1 | The library database version it was made from. |
| `salvage` | boolean | `true` for "Export what can be read" after a library couldn't be opened or was repaired. Such a file may be incomplete. Absent or `false` otherwise. |
| `items` | array of items | Your saved items. |
| `playlists` | array of playlists | Your playlists. |
| `engagementEvents` | array of events | Your viewing and listening history, for the items in `items`. |
| `deletedItemHistory` | array of deleted items | The history of items you deleted (see below). Absent in files from versions before it was added. |
| `settings` | object | Setting name → value, exactly as stored. Unknown settings are kept. |

All times are UTC in ISO 8601 (`2026-11-28T09:30:00Z`). All IDs are lower-case UUIDs.

## Item

| Field | Type | Meaning |
|-------|------|---------|
| `id` | UUID | Item ID. |
| `kind` | string | `video`, `podcast_episode`, `article`, `link`, `local_media`, `show` or `playlist` (others may appear). |
| `source` | string | Where it came from, e.g. `youtube`, `podcast`, `web`, `local_folder`. |
| `url` | string or null | The item's web address. Null for items from your own folders. |
| `title` | string, 1–500 characters | Title. |
| `thumbnailUrl` | string or null | Thumbnail image address. |
| `durationSeconds` | integer ≥ 0 or null | Length, when known. |
| `state` | string | `unplayed`, `in_progress` or `finished`. |
| `progressSeconds` | integer ≥ 0 | How far you got. |
| `availability` | string | `available` or `unavailable` (removed at the source). |
| `savedAt`, `createdAt`, `updatedAt` | date-time | When it was saved, created and last changed. |
| `metadata` | object | Source-specific details. Text that wasn't valid JSON is kept under `_unparsedText`. |
| `notes` | array of notes | Your notes on this item, oldest first. |
| `sharedText` | string or null | Text that came with the link when you shared it to MeTime. |
| `sharedFromApp` | string or null | The app you shared it from, when known: a name such as `youtube` or `chrome`, or `android:<package>`. |
| `sharedFromBasis` | string or null | How that was known: `reported` (the system said), `inferred` (from the link or text) or `unknown`. |
| `visibility` | string or null | Whether anyone can see it without signing in: `public` or `private`; null when not known (only Facebook items so far). |
| `embeddable` | boolean or null | Whether its source's player inside MeTime can show it; null when not known (only Facebook items so far). |
| `show` | object | Only for podcasts and blogs (`kind: "show"`): the feed (below). |
| `episodes` | array of episodes | Only for podcasts and blogs: their episodes or posts, newest first (below). |

### Show

A podcast or blog followed through its feed. Its username and password are never exported.

| Field | Type | Meaning |
|-------|------|---------|
| `feedUrl` | string | The feed's address. |
| `type` | string | `podcast`, `blog` or `pending` (not read yet); others may appear. |
| `author` | string or null | Who publishes it. |
| `description` | string or null | Its description, as plain text. |
| `webUrl` | string or null | Its website. |
| `lastCheckedAt` | date-time or null | When MeTime last checked the feed. |
| `feedAddressMayBePrivate` | boolean | `true` when the address may itself give access to a private feed (a key or token in it). Treat such a file with care. |

### Episode

An episode or post. Post and show-note text isn't exported: it's the publisher's, and the feed has it.

| Field | Type | Meaning |
|-------|------|---------|
| `id` | UUID | Episode ID; history events name it in `episodeId`. |
| `key` | string | What identifies it in its feed. |
| `title` | string | Title. |
| `publishedAt` | date-time or null | When it was published. |
| `durationSeconds` | integer ≥ 0 or null | Length, when known. |
| `mediaUrl`, `webUrl` | string or null | Its audio or video file, and its web page. |
| `state` | string | `unplayed`, `in_progress` or `finished`. |
| `progressSeconds` | integer ≥ 0 | How far you got. |
| `finished` | boolean | Whether you finished it. |
| `inFeed` | boolean | `false` when the feed no longer lists it (kept because you played it). |

## Note

| Field | Type | Meaning |
|-------|------|---------|
| `id` | UUID | Note ID. |
| `body` | string, 1–20,000 characters | The note. |
| `createdAt`, `updatedAt` | date-time | When it was written and last changed. |

## Playlist

| Field | Type | Meaning |
|-------|------|---------|
| `id` | UUID | Playlist ID. |
| `name` | string, 1–100 characters | Name. |
| `sortIndex` | integer | The playlist's place in your list of playlists. |
| `createdAt`, `updatedAt` | date-time | When it was created and last changed. |
| `itemIds` | array of UUIDs, no repeats | The Library items in playlist order. |
| `entries` | array of entries | Every entry in playlist order: `{"itemId": UUID}` for a Library item or `{"episodeId": UUID}` for a show's episode (see `episodes` on the show). Added with playlists of episodes; files from older versions don't have it. |

Deleted playlists, including one still waiting out its Undo, aren't exported.

## Engagement event

| Field | Type | Meaning |
|-------|------|---------|
| `id` | UUID | Event ID. |
| `itemId` | UUID | The item it's about. |
| `type` | string | `saved`, `opened`, `finished` or `time_spent`. |
| `occurredAt` | date-time | When it happened. |
| `durationSeconds` | integer ≥ 0 or null | Time spent (for `time_spent`). |
| `isEstimated` | boolean | True when the time was estimated rather than measured. |
| `episodeId` | UUID | Only for podcasts and blogs: the episode the event is about (`itemId` is the show). |

## Deleted item history

For each item you deleted: no title, link, picture, shared text or notes.

| Field | Type | Meaning |
|-------|------|---------|
| `id` | UUID | Item ID. |
| `kind` | string | As for items. |
| `source` | string | As for items. |
| `durationSeconds` | integer ≥ 0 or null | Length, when known. |
| `deletedAt` | date-time | When you deleted it. |
| `events` | array of engagement events | Its history, oldest first. |

## Example

```json
{
  "format": "metime-library-export",
  "formatVersion": 1,
  "exportedAt": "2026-11-28T09:30:00Z",
  "app": { "version": "1.0.0 (42)", "platform": "ios", "schemaVersion": 1 },
  "salvage": false,
  "items": [
    {
      "id": "3f2504e0-4f89-41d3-9a0c-0305e82c3301",
      "kind": "video",
      "source": "youtube",
      "url": "https://www.youtube.com/watch?v=abc123",
      "title": "How to brew pour-over coffee",
      "thumbnailUrl": null,
      "durationSeconds": 612,
      "state": "in_progress",
      "progressSeconds": 240,
      "availability": "available",
      "savedAt": "2026-11-20T18:02:11Z",
      "createdAt": "2026-11-20T18:02:11Z",
      "updatedAt": "2026-11-21T07:45:00Z",
      "metadata": { "channel": "Coffee Corner" },
      "notes": [
        {
          "id": "9b1deb4d-3b7d-4bad-9bdd-2b0d7b3dcb6d",
          "body": "Try 1:16 ratio",
          "createdAt": "2026-11-21T07:46:00Z",
          "updatedAt": "2026-11-21T07:46:00Z"
        }
      ]
    }
  ],
  "playlists": [
    {
      "id": "1b9d6bcd-bbfd-4b2d-9b5d-ab8dfbbd4bed",
      "name": "Sunday morning",
      "sortIndex": 0,
      "createdAt": "2026-11-20T18:05:00Z",
      "updatedAt": "2026-11-20T18:05:00Z",
      "itemIds": ["3f2504e0-4f89-41d3-9a0c-0305e82c3301"],
      "entries": [{ "itemId": "3f2504e0-4f89-41d3-9a0c-0305e82c3301" }]
    }
  ],
  "engagementEvents": [
    {
      "id": "6ec0bd7f-11c0-43da-975e-2a8ad9ebae0b",
      "itemId": "3f2504e0-4f89-41d3-9a0c-0305e82c3301",
      "type": "time_spent",
      "occurredAt": "2026-11-21T07:41:00Z",
      "durationSeconds": 240,
      "isEstimated": false
    }
  ],
  "settings": {
    "privacy.crash_reports": { "enabled": false, "consentedAt": null }
  }
}
```

## How the file is written

The export is written to a temporary file in MeTime's cache, flushed, then renamed to its final
name; only then is the share sheet offered (FR-021). A cancelled or interrupted export never
leaves a file that looks complete, and leftover temporary files are deleted the next time MeTime
starts.
