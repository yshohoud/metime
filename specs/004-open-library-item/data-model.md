# Data Model: Open items from the Library

**Feature**: [spec.md](./spec.md) | **Plan**: [plan.md](./plan.md) | **Date**: 2026-12-01

## Storage: no schema change

The library stays at **schema version 2** (feature 003). Everything this feature reads and writes
already exists (`specs/001-app-core-settings/data-model.md`, feature 003's data model):

| Table.column | Used for | Rules (unchanged unless noted) |
|--------------|----------|-------------------------------|
| `content_item.url` | What to open | Opened only when `http`/`https` with a host and no credentials (FR-003, research R8) |
| `content_item.source` | Choosing the source profile (research R1) | Unknown keys use the web profile |
| `content_item.state` | `unplayed`, `in_progress`, `finished` | Transitions below |
| `content_item.progress_seconds` | Resume point for videos | `0 ≤ value ≤ duration_seconds` when that's known (a shorter reported length caps the position); 0 for live streams |
| `content_item.duration_seconds` | Progress bar | Updated when the player reports a different length (edge case); for YouTube, cleared with the position 30 days after the player last reported them (research R11) |
| `content_item.metadata` → `youtube.playerDataAt` | When the player last reported position and length (research R11) | Epoch ms; absent for other sources |
| `setting` → `youtube.notice_accepted_at` | The one-time YouTube notice was accepted (FR-026) | object `{ "at": int }`; absent = not yet |
| `content_item.deleted_at` | A session writes nothing for a deleted item | Feature 003 |
| `engagement_event` | `opened`, `time_spent`, `finished` | `time_spent` needs `duration_seconds ≥ 0`; `is_estimated` 0 or 1 |

No fixture database is needed (invariant 3 applies to schema changes only). Every write still goes
through `Validation` (invariant 4).

### New queries (no new columns)

| File | Query | Purpose |
|------|-------|---------|
| `ContentItem.sq` | `setState(state, updatedAt, id)` | Mark finished / not finished, page reaches 10 s |
| `ContentItem.sq` | `setProgress(state, progressSeconds, updatedAt, id)` | Player progress (may already be covered by `setPlayback`; reuse it) |
| `ContentItem.sq` | `setDuration(durationSeconds, updatedAt, id)` | Player reports a different length |
| `EngagementEvent.sq` | `hasTimeSpentAtLeast(itemId, seconds)` | "Mark as not finished" rule (FR-040) |

## Item state transitions

```text
                 page/post: one opening visible ≥ 10 s (FR-042)
                 video: first progress saved (FR-022)
   unplayed ───────────────────────────────────────────────► in_progress
      ▲  ▲                                                     │   ▲
      │  │ Mark as not finished, no progress and              │   │ video opened again
      │  │ no time_spent ≥ 10 s (FR-040)                      │   │ (replay, FR-023)
      │  │                                                     ▼   │
      │  └──────────────────────────────────────────────── finished ◄── video ended (FR-023)
      │                                                        ▲      Mark as finished (FR-040/041)
      └── Mark as finished from unplayed ─────────────────────┘
                     Mark as not finished, with progress or time_spent ≥ 10 s → in_progress
```

- Opening never sets `finished` for pages and posts, and never changes a finished page or post.
- Replaying a finished video starts from 0 and sets `in_progress` on the first saved progress.
- `Unknown(raw)` states (from a newer version) are never changed by opening; the menu offers
  nothing for them (invariant 5).

## Engagement events written

| When | Event | `duration_seconds` | `is_estimated` |
|------|-------|--------------------|----------------|
| `ItemOpener.open` succeeds | `opened` | — | 0 |
| Session closes, visible time ≥ 2 s, any viewer | `time_spent` | visible seconds | 1 (never derived from player events, research R11) |
| Video ends, or Mark as finished | `finished` | — | 0 |

One `opened` per session; a second `open` for an item with a live session returns that session
and writes nothing (edge case "Opening twice quickly").

## Domain types (core, not stored)

### `SourceProfile` (research R1)

| Field | Type | Notes |
|-------|------|-------|
| `key` | String | The `content_item.source` value it handles (`youtube`, `facebook`, …) |
| `app` | `ExternalApp?` | The source's own app, if it has one |
| `viewerFor(item)` | `ViewerPlan` | Pure function of the item; defaults to the in-app browser |
| `protocol` | `PlayerProtocol?` | Parses the embed page's messages; null for the in-app browser |

`SourceProfiles.all`: the registry; `SourceProfiles.forSource(key)` falls back to `WebProfile`.
This feature's profiles: `YouTubeProfile` (embed + app), `FacebookProfile` (embed + app),
`InstagramProfile`, `TikTokProfile`, `XProfile`, `ThreadsProfile`, `SpotifyProfile` (app only),
`WebProfile` (default, no app).

### `ExternalApp`

| Field | Type | Rule |
|-------|------|------|
| `id` | String | Stable key, e.g. `instagram` |
| `name` | String | Shown as "Open in <name>"; a brand name, not translated |
| `iosProbeScheme` | String | Must be in `LSApplicationQueriesSchemes` (research R10) |
| `androidPackages` | List<String> | Every one must be in the manifest's `<queries>` (research R10); several when the app ships one package per region (TikTok) |
| `hosts` | Set<String> | Web hosts (no `www.`) whose links the app claims, short and older ones included; a page on one of them is the app's (iOS leaves out "Open in browser" there, research R2). Matches what `SourceRecognizer` accepts for the source (SourceProfilesTest) |
| `positionParameter` | String? | The query parameter that starts a video at a position (YouTube's `t`) |
| `addressFor(url, positionSeconds?)` | String | An https address; adds `positionParameter` when set |

### `ViewerPlan` (sealed)

| Case | Fields |
|------|--------|
| `InAppBrowser` | `url`, `app: ExternalApp?` |
| `Embedded` | `page: EmbedPage`, `startAtSeconds`, `app: ExternalApp?`, `url` (the item's address), `tracksPlayback` (a player, not a post) |
| `NotOpenable` | `reason: NOT_A_WEB_ADDRESS \| LOCAL_FILE_NOT_SUPPORTED_YET \| UNAVAILABLE` |

### `EmbedPage`

| Field | Type | Rule |
|-------|------|------|
| `html` | String | Built by the profile; every inserted value escaped (research R8) |
| `baseUrl` | String | `https://<app id>`, lowercased, read at run time; the app identification YouTube requires (research R4, FR-051) |
| `allowedHosts` | Set<String> | Hosts MeTime's own page may load scripts and frames from (its CSP). It never applies inside the player's or plugin's frame, whose subframes and resources are never filtered (research R11). Main-frame navigations away from the page are handed on by `linkTarget` |
| `linkTarget` | `SOURCE_APP_OR_BROWSER \| IN_APP_BROWSER` | Where links tapped in the embed go: YouTube → its app when installed, else the default browser (research R11); Facebook → the in-app browser (FR-031) |
| `aspectRatio` | Float | 16:9, 9:16 for YouTube Shorts, `null` = fit content (Facebook) |
| `unavailableAfterMillis` | Long? | Facebook: no `ready` within 8 s means unavailable (research R5) |

### `ViewingSession`

| Field | Notes |
|-------|-------|
| `itemId`, `plan` | |
| `visibleMillis` | Sum of shown→hidden intervals |
| `lastSavedProgressAt` | For the 10-second cadence |
| `state` | `OPEN` → `CLOSED`; nothing is written after `CLOSED` |

Owned by `ItemOpener` (one live session per item). All changes run on the library dispatcher,
which runs one task at a time (Constitution VIII: single owner). A session starts hidden: time
counts from the viewer's first `shown`.

### `PlayerEvent` (from contracts/embed-bridge.md)

`Ready(durationSeconds?)`, `Playing(positionSeconds)`, `Paused(positionSeconds)`,
`Position(positionSeconds, durationSeconds?)`, `Ended`, `Error(kind)` where kind is
`NOT_EMBEDDABLE`, `UNAVAILABLE`, `NETWORK`, `OTHER`. Anything else is ignored and counted.
