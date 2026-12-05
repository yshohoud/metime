# Data model: Podcasts and blogs from their feeds

Library schema **2 → 3** (migration `2.sqm`), plus one new platform store for credentials. Decisions
in [research.md](./research.md) R1, R5, R7, R8, R14.

Conventions as in features 001–003: timestamps are UTC epoch milliseconds; enumerated columns are
plain `TEXT` with no `CHECK`, mapped to `Unknown` in the domain so values written by a newer version
survive; comments stay outside `CREATE` statements.

## content_item (existing): new kind

| Change | Detail |
|--------|--------|
| `kind = 'show'` | A podcast or blog. `source = 'rss'`. `url` is the feed address (never containing a user or password). `identity_key` is the normalised feed address after redirects (R6), so the existing unique index prevents duplicates. `title`, `thumbnail_url`, `duration_seconds` (null) as for other items. `state`/`progress_seconds` stay `unplayed`/0 (shows aren't finished as a whole, FR-004). |

`ItemKind` gains `Show` (`raw = "show"`). Older app versions map it to `ItemKind.Unknown` and show a
generic link card (no data lost).

## feed_show (new)

One row per show item.

| Column | Type | Rules |
|--------|------|-------|
| `item_id` | TEXT PK | FK → `content_item.id` ON DELETE CASCADE |
| `show_type` | TEXT | `podcast` \| `blog` \| `pending` (before the first successful read) |
| `feed_url` | TEXT NOT NULL | https only (R4); equals `content_item.url`; updated when the feed moves (R7) |
| `pending_lookup` | TEXT | `apple_podcasts:<id>` while an Apple Podcasts link waits to be turned into a feed address (R6); null otherwise |
| `author` | TEXT | ≤ 300 chars, plain text |
| `description` | TEXT | sanitised HTML (R10), ≤ 64 KB |
| `web_url` | TEXT | http(s) only |
| `artwork_url` | TEXT | https only; also copied to `content_item.thumbnail_url` for the card |
| `etag` | TEXT | from the last 200 answer, ≤ 256 chars |
| `last_modified` | TEXT | from the last 200 answer, ≤ 64 chars |
| `last_checked_at` | INTEGER | last attempt that reached the server (200/304/4xx/5xx) |
| `last_success_at` | INTEGER | last 200 or 304 |
| `last_outcome` | TEXT | `ok` \| `not_modified` \| `sign_in_failed` \| `not_a_feed` \| `gone` \| `server_error` \| `network` \| `too_large` \| `insecure` |
| `needs_sign_in` | INTEGER 0/1 | the server asked and no working credentials are stored |
| `has_credentials` | INTEGER 0/1 | a credential is in the `CredentialStore` (never the secret itself) |
| `episode_count` | INTEGER ≥ 0 | maintained in the merge transaction |
| `new_count` | INTEGER ≥ 0 | maintained by the merge and every state change |
| `first_filled` | INTEGER 0/1 | the first successful read has happened (R7 first-fill rule) |
| `older_not_kept` | INTEGER 0/1 | the feed has untouched episodes beyond the 1,000 kept (R7) |
| `created_at`, `updated_at` | INTEGER | |

Index: `feed_show_due (last_checked_at)` for "Library shown" checks.

## feed_episode (new)

| Column | Type | Rules |
|--------|------|-------|
| `id` | TEXT PK | random UUID |
| `show_id` | TEXT NOT NULL | FK → `feed_show.item_id` ON DELETE CASCADE |
| `episode_key` | TEXT NOT NULL | identity within the show (R7): guid/id, else enclosure, else link, else `hash:<sha256(title+date)>`; ≤ 1,000 chars |
| `title` | TEXT NOT NULL | 1–500 chars, plain text (fallback: the date, then "Untitled") |
| `summary` | TEXT | plain text, ≤ 300 chars, for rows |
| `content` | TEXT | sanitised HTML (R10), ≤ 512 KB |
| `content_hash` | TEXT | SHA-256 of `content` (hex); a refresh finds edits without reading the content (R7) |
| `content_is_full` | INTEGER 0/1 | 1 when from `content:encoded` / `atom:content` (R10 summary banner) |
| `published_at` | INTEGER | null when the feed has no usable date |
| `feed_order` | INTEGER NOT NULL | position in the latest feed (0 = first); orders undated episodes |
| `duration_seconds` | INTEGER ≥ 0 | from the feed, replaced by the player's (R8) |
| `media_url` | TEXT | https only; null for posts and file-less episodes |
| `media_type` | TEXT | `audio` \| `video` \| `other` |
| `media_mime` | TEXT | as given, ≤ 100 chars |
| `web_url` | TEXT | http(s) only |
| `artwork_url` | TEXT | https only, only when different from the show's |
| `state` | TEXT NOT NULL DEFAULT 'unplayed' | `unplayed` \| `in_progress` \| `finished` (same values as items) |
| `progress_seconds` | INTEGER NOT NULL DEFAULT 0 | ≥ 0 |
| `is_new` | INTEGER NOT NULL 0/1 | R7, FR-033 |
| `in_feed` | INTEGER NOT NULL DEFAULT 1 | 0 = no longer in the feed, kept because used (FR-061) |
| `first_seen_at` | INTEGER NOT NULL | |
| `updated_at` | INTEGER NOT NULL | |

Indexes: `UNIQUE (show_id, episode_key)`; `(show_id, published_at DESC, feed_order)` for the
show's list; `(show_id, is_new) WHERE is_new = 1`.

**Ordering on the show's screen**: `published_at DESC NULLS LAST, feed_order ASC` (FR-030).

## engagement_event (existing): new column

| Column | Type | Rules |
|--------|------|-------|
| `episode_id` | TEXT NULL | FK → `feed_episode.id` ON DELETE SET NULL; set for events about an episode. `item_id` is then the show's item. |

Existing events keep `episode_id = NULL`. Insights (later) count an episode's events under its show.
New index: `engagement_event_episode (episode_id) WHERE episode_id IS NOT NULL`.

"Used" for the removal rule (R7): `state <> 'unplayed' OR progress_seconds > 0 OR` an event exists
with this `episode_id`.

## Migration 2 → 3 (`2.sqm`)

1. `CREATE TABLE feed_show …`, `CREATE TABLE feed_episode …` and their indexes.
2. `ALTER TABLE engagement_event ADD COLUMN episode_id TEXT REFERENCES feed_episode(id) ON DELETE SET NULL;`
   and its partial index.
3. Existing items saved from feeds by feature 003 (`source = 'rss'`, kind `link`) are left as they
   are: they stay links. The user can "Follow as a blog" (R6) to make a show.

Non-lossy: no existing row changes. Feature 003's backup-before-migrate and `MigrationFixturesTest`
apply; a schema-2 fixture with items, notes, playlists and events is already in
`shared/src/commonTest/resources/fixtures/`, and a schema-3 fixture with shows and episodes is added
for the next schema change (`./gradlew :shared:generateFixtures`).

## CredentialStore (new platform store, not in the library)

| Field | Detail |
|-------|--------|
| key | the show's item id |
| host | the feed's host at the time of saving; sending is refused to any other host (R5) |
| username | as entered |
| password | as entered; never leaves the store except to build an `Authorization` header or a `URLCredential` |

iOS: Keychain internet password, `AfterFirstUnlockThisDeviceOnly`. Android: Keystore AES-GCM
encrypted file in `noBackupFilesDir`. Operations: `put`, `get`, `remove`, `removeAll` (Erase).
Exceptions are specific (`CredentialStoreUnavailable` when the device is locked before first unlock,
for example); a failure to read means "needs sign-in", never a crash or a silent send without them.

## Domain types (core)

```text
Show            itemId, type(Podcast|Blog|Pending), title, author, descriptionHtml, webUrl,
                artworkUrl, episodeCount, newCount, needsSignIn, hasCredentials,
                lastSuccessAt, lastOutcome
ShowSummary     type, episodeCount, newCount, needsSignIn, lastCheckFailed   (on FeedItem, R12)
Episode         id, showId, title, summary, publishedAt, durationSeconds, media(Audio|Video|None),
                webUrl, artworkUrl, state, progressSeconds, isNew, inFeed, contentIsFull
EpisodePage     sanitised html + isFull + webUrl                              (reader, R10)
ParsedFeed      type, title, author, description, webUrl, artworkUrl, newFeedUrl, items[]
ParsedItem      key, title, summary, content, contentIsFull, publishedAt, durationSeconds,
                mediaUrl, mediaMime, webUrl, artworkUrl
FeedFetch       showId, url, ifNoneMatch, ifModifiedSince, maxBytes, authorization?
AuthChallenge   scheme(Basic|Digest), realm, nonce, qop, algorithm, opaque   (R5)
```

## State transitions

**Show (`feed_show.last_outcome`, `needs_sign_in`)**

```text
pending ──first 200──► ok ◄──200/304── (ok | any failure)
   │                    │
   │                    ├─401 without credentials──► needs_sign_in ──user signs in──► (check) ok
   │                    ├─401 with credentials────► sign_in_failed (needs_sign_in = 1)
   │                    ├─moved to another host with credentials─► needs_sign_in (credentials removed)
   │                    └─network / 5xx / too large / not a feed──► failure kept, episodes unchanged
   └─404/410 on first read──► gone (the show stays, says so, offers "Open in browser" and delete)
```

**Episode (`state`, `progress_seconds`, `is_new`)**: as items in feature 004, driven by
`ListeningSession` (R8) or the reader's `ViewingSession`:

```text
unplayed ──10 s of play / on screen──► in_progress ──end, or stop in last 15 s / 2%──► finished
   ▲                                     │                                               │
   └────────────── Mark as not finished ─┴───────────── Mark as not finished ────────────┘
any ── Mark as finished ──► finished           is_new: 1 ──play/open/mark/"Mark all as seen"──► 0
```

## Validation (core `Validation`, before any write)

- Every address: parsed, scheme `https` (feeds, media, artwork) or `http(s)` (web pages, which
  open in the in-app browser), no user info, ≤ 2,048 chars; otherwise dropped (field null).
- Text fields trimmed, control characters removed, length caps above.
- Dates: RFC 822 (RSS) and RFC 3339 (Atom), with the common sloppy variants (two-digit years,
  missing seconds, named zones); unparseable → null.
- Durations: `itunes:duration` as seconds, `MM:SS` or `HH:MM:SS`; ≤ 7 days; otherwise null.
