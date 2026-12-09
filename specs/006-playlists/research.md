# Research: Playlists

Decisions for [plan.md](./plan.md). Each one says what was chosen, why, and what else was weighed.
Code facts were checked against `main` at d443697 (2026-12-08).

## R1. Storage: build on the playlist tables feature 001 created

**Decision**: Keep `playlist` and `playlist_entry` (schema 1, `Playlist.sq`) and change them in a
migration to schema 4 (`3.sqm`):

- `playlist_entry` is rebuilt (SQLite can't change a primary key) with its own `id`, a nullable
  `item_id` *or* `episode_id` (exactly one, by CHECK), unique per playlist for each, and a plain
  index on `(playlist_id, position)` instead of `UNIQUE (playlist_id, position)`. Existing rows
  copy across (nobody can have any yet: there was no UI, but fixtures and exports may).
- `playlist` gains `deleted_at` (undo, R4) and the play-through state (R6): `resume_entry_id`,
  `play_from_start`.
- `episode_id` references `feed_episode (id) ON DELETE CASCADE`, as `item_id` does `content_item`.

**Rationale**: The export, erase, duplicate-merge (`moveEntriesToItem`) and repair code already know
these tables; reusing them keeps one model. A unique position makes every reorder a two-step
shuffle in SQLite (it checks UNIQUE row by row); dense positions rewritten in one transaction are
simpler, and a repository invariant test keeps them 0..n-1.

**Alternatives**: A new table set (orphans the old one and its export field); keeping the composite
key and storing episodes as Library items (episodes are deliberately never `content_item` rows,
005 R1); fractional positions (no rewrite, but drifting precision and harder to test).

## R2. What a playlist can hold, and how each entry plays

**Decision**: An entry is a Library item or a show episode (spec Clarifications). The core decides
how each entry plays, from data it already has:

| Entry | Plays as | Who |
|-------|----------|-----|
| Episode with a media file | **Listen**: audio or video in MeTime's player | `Listening.play(episodeId)` (005) |
| Library item whose viewer plan is `Embedded` with `tracksPlayback` (YouTube, Spotify) | **Watch**: MeTime's embed viewer; its `Finished` update ends the item | `ItemOpener` (004) |
| Episode without a file (a blog post), any other Library item (article, link, social post, saved YouTube playlist, saved single podcast episode link) | **Open and wait** in MeTime's viewer (reader, in-app browser, embedded post) | `ItemOpener` / `Shows.openEpisode` |
| Unavailable item, a `NotOpenable` plan, or a deleted show's episode | **Pass over** with a brief message (FR-046) | core |

Items open in a playlist exactly as from the Library, following the "Open items in their source
app" setting (`open.in_source_app`, 004 FR-055; owner's decision, 2026-12-08). When an item is
handed to its source's app (for example a YouTube video to the YouTube app), MeTime can't tell
when it ends, so that entry becomes **open and wait**: the play-through waits on it, and when the
user comes back to MeTime the playlist shows the entry with Next; tapping Next plays the next item.
With the setting off, or the app not installed, items play in MeTime as in the table.

**Rationale**: The user's setting means the same thing everywhere; the classification reuses 004's
viewer plans and 005's player, so nothing is decided twice. Spotify's embed already reports playback
(`tracksPlayback`), so it plays through like YouTube.

**Alternatives**: Ignoring `open.in_source_app` inside playlists so every item plays in MeTime and
chains by itself (first proposal; rejected by the owner: the setting should hold everywhere); a
per-kind list in the apps (would drift between platforms).

## R3. Play-through rules (core, pure)

**Decision**: A pure `PlaylistQueue` computes, from the ordered entries with their state and
availability: where Play starts (the resume entry if still in the list, else the first unfinished
entry), the next and previous entries, and whether everything is finished. Rules (FR-040–FR-049):

- Next and auto-advance skip finished entries (`state = finished`, Library or episode) except in
  from-the-beginning mode; Previous goes to the entry just before, finished or not.
- Previous within the first 5 seconds of an item goes back an entry; later it restarts the item
  (the app passes the position).
- Unplayable entries are passed over with a message; after the last entry to play, the session ends.
- A reorder or removal during play recomputes the queue around the current entry; removing the
  current entry moves on to the next.
- "Finished" for articles and posts is only the user's mark (004 Clarifications): an article never
  counts as finished because it was opened or passed with Next.

**Rationale**: These rules are the part most likely to differ between platforms and the easiest to
test exhaustively as a pure function (Constitution V, IX).

**Alternatives**: Letting each app's player hold a queue (Media3 playlists can't hold a YouTube
embed or an article; two queues drift).

## R4. Deleting, removing and undo

**Decision**:

- **Delete a playlist**: soft delete (`deleted_at`), hidden everywhere; Undo clears it. Deleted
  playlists older than one day are purged at start-up (with their entries, by cascade).
- **Remove an entry**: deleted in one transaction that closes the gap; the call returns a
  `RemovedEntry` (target, playlist, position, added time), and Undo reinserts it at that position.
  The token lives in memory: if MeTime is closed during the undo offer, the removal stands.
- **Delete a Library item or a show**: unchanged (003): the item is marked deleted and its entries
  stay. Entry queries join through `content_item` (and, for episodes, through `feed_episode` to the
  show's `content_item`) and hide deleted ones, so Undo restores them in place (FR-032).
- Item counts, totals and "3 of 12" count only visible entries.

**Rationale**: Matches the Library's undo (003 FR-029, FR-030) where data must survive, and stays
simple where it needn't (a removed entry is cheap to recreate by hand).

**Alternatives**: Soft-deleting entries too (a column and a filter on every entry query for little
gain).

## R5. Episodes in playlists aren't dropped from their show

**Decision**: `FeedMerge` keeps an episode the user used (005 R7: played, progress or events). An
episode in a live playlist now also counts as used (`isUsed`), so a feed that stops listing it
doesn't delete it, and the playlist keeps working (spec Edge Cases).

**Rationale**: Otherwise a playlist entry would silently disappear at the next feed check.

**Alternatives**: Copying the episode into the playlist (a second copy of its state and progress).

## R6. One play-through session, with a place kept per playlist

**Decision**: A core `PlaylistPlayback` owns at most one live play-through (like `Listening` owns one
listening session; Constitution VIII single owner). It exposes a `StateFlow` of the current step
(playlist, entry, "n of m", mode, what to show: listen, watch, open and wait, waiting in the
background, ended) and takes the user's and players' facts: `play(playlistId, fromEntry?,
fromBeginning)`, `next()`, `previous(positionSeconds)`, `itemEnded()`, `itemFailed()`, `stop()`.
The place is written to the playlist (`resume_entry_id`, `play_from_start`) on every step, so Play
continues after MeTime restarts (FR-040, FR-048). Starting anything outside the playlist (a Library
item, an episode from a show) stops the session at its entry.

Progress, finished state and engagement events stay where they are: `ListeningSession` (005) and
`ViewingSession` (004) record them per item exactly as from the Library (FR-044). The playlist
session never writes item state.

**Rationale**: The apps only render steps and report facts; the order, the resume place and the
skip rules are shared and tested once.

**Alternatives**: A separate play-state table (one row per playlist with the same two fields; no
benefit over two columns).

## R7. Android players: chaining Media3, the embed viewer and the viewers that wait

**Decision** (Android is built first, spec Clarifications):

- **Listen**: `EpisodePlayer` (Media3) plays as today. While a playlist plays, the session's player
  is wrapped in a `ForwardingPlayer` that offers `COMMAND_SEEK_TO_NEXT`/`PREVIOUS` and routes them
  to `PlaylistPlayback`, so the notification, lock screen, headphones and Android Auto get next and
  previous (FR-047). Media3 is never given the whole playlist: it can't hold an embed or an article.
- **Watch**: `EmbedViewerActivity` gains a playlist bar (name, "3 of 12", Previous, Next). On its
  existing `Finished` update it asks for the next step; another embedded item loads in the same
  activity, and its existing `Ready` → play rule starts it because it's on screen (YouTube's
  autoplay rule, 004). An audio item closes the viewer and starts the player.
- **Handed to another app** (R2): the app opens the item as from the Library and, when it went to
  the source's app, calls `PlaylistPlayback.handedOff()`. MeTime's playlist screen stays underneath
  with a "Continue: Next" banner for that entry, shown when the user returns.
- **Open and wait**: the reader and the embedded-post viewer are MeTime screens and get the same
  bar. Links open in Custom Tabs with an action button "Next in playlist"
  (`CustomTabsIntent.Builder.setActionButton`, a `PendingIntent` back to MeTime); closing the tab
  returns to the playlist with a "Continue: Next" banner.
- **Background** (FR-047): MeTime's foreground state comes from `ProcessLifecycleOwner`. When the
  next step is Watch or Open and MeTime isn't in front, the session waits: the media notification
  shows "Up next: <title>" paused, and Play brings MeTime forward at that item (the session's
  activity) instead of playing. To verify early in implementation: the paused placeholder in
  Media3 (a metadata-only item) behaves on Android 13–16 and in Android Auto.

**Rationale**: Uses each platform piece for what it already does well; the queue stays in the core.

**Alternatives**: Opening links in MeTime's own WebView to show the bar (loses the platform browser
004 FR-011 chose, sign-ins and autofill); a floating overlay over Custom Tabs (needs the overlay
permission).

## R8. The share confirmation with "Add to playlist" (Android)

**Decision**: On Android the saved confirmation is a Toast today (`ShareMessage.Brief`), and a
Toast can't hold a button. It becomes a compact bottom card in the translucent `ShareActivity`, in
the same idiom as `ShareFailureCard`: "Saved to Me Time" and an "Add to playlist" button.

- It appears within the existing budget (003 FR-006: within 1 second) and closes by itself after
  4 seconds, or the time `AccessibilityManager.getRecommendedTimeoutMillis` gives with a screen
  reader (FR-022). Any touch stops the timer; it never closes under the user's finger.
- The button opens the playlist choice (the same component as the Library's) in the share
  activity; after a choice it says "Added to <name>" briefly and finishes, back in the app shared
  from (FR-021).
- `Saved(itemId)` and `AlreadySaved` add that item. `Queued` (the library was busy; the share is in
  the inbox, 003 R1) has no item yet: the choice is written into the inbox entry (`playlistIds`, a
  new optional field, entry `v` unchanged since readers ignore unknown fields) and applied when the
  inbox is drained. Failures show no button (FR-020).
- iOS (later): the extension's existing compact sheet gains the button; the extension already
  opens the library and must release it before suspension (0xdead10cc), so the add happens inside
  that window. Detailed in the iOS phase.

**Rationale**: The only way to offer a button on Android while staying brief and non-blocking;
reuses the failure card's look and timing rules.

**Alternatives**: A notification with an action (slow, needs the notification permission, and
noisy); a Snackbar (needs a window anyway, so the same as a card).

## R9. Screens on Android

**Decision**: The Playlists tab replaces `PlaylistsEmptyState` with a list (Compose `LazyColumn`,
paged like the Library) and keeps the empty state for zero playlists. A playlist screen lists its
entries with the Library's card rows, Play and "Play from the beginning", and reordering by
long-press drag (a maintained Compose reorder approach chosen in implementation; no new dependency
unless it's small and permissively licensed) plus TalkBack custom actions (move up, down, to top,
to bottom; FR-030). "Add to playlist" joins `LibraryCardMenu` and the show screen's episode rows;
the choice is a bottom sheet. Undo uses the Library's snackbar pattern.

**Rationale**: Same components and patterns as features 002–005, so the screens look and behave
like the rest of MeTime.

## R10. Export, backup and erase

**Decision**: The export keeps `itemIds` (Library items in order, as today, so older readers keep
working) and adds `entries`, the full order with each entry as `{"itemId": …}` or
`{"episodeId": …}`. Additive: `formatVersion` stays 1 (readers ignore unknown fields). Deleted
playlists aren't exported. Erase already removes the tables. There is no library *import* in
MeTime yet: moving phones uses the device backup (001 FR-027), which carries the database, so the
spec's "restored on import" means the backup restore; FR-050 is worded to match.

## R11. Limits and performance

**Decision**: 5,000 entries per playlist and 100-character unique names (case-insensitive, after
trimming) are enforced in the core with typed results. Entry lists page like the Library (keyset
on position); playlist rows carry their count and total from one aggregate query; the first
entry's picture uses the kept-picture path. A 1,000-entry playlist opens and scrolls without jank
(SC-005); reordering rewrites at most the moved range in one transaction.

## R12. Privacy, logging and invariants

**Decision**: Nothing new leaves the device (FR-053): playlists add no requests. Playlist names are
the user's content, so they follow the titles rule: never logged (Constitution X), never in
diagnostics. `docs/REVIEW_INVARIANTS.md` gains the playlist rules: entries never delete items, one
live play-through, names never logged. No privacy policy change.
