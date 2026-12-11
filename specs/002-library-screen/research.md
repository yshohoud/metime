# Research: Library screen, first iteration

Decisions for [spec.md](./spec.md). Each one records what was chosen, why, and what else was
considered. Feature 001's [research](../001-app-core-settings/research.md) still applies (stack,
core architecture, colour engine, testing strategy).

## R1. Reading the library page by page

**Decision**: The shared core adds a `LibraryFeed` that returns pages of display-ready items using
**keyset paging** on `(saved_at DESC, id DESC)`: each page starts after the last item of the
previous one. A page is 60 items. The note indicator comes from a correlated
`EXISTS (SELECT 1 FROM note WHERE item_id = …)` in the same query.

**Rationale**: Keyset paging costs the same at item 10,000 as at item 1 (OFFSET grows linearly),
never skips or repeats items when rows are inserted during scrolling (FR-001, FR-004), and the
`id` tie-break gives the stable order FR-002 asks for. The existing `saved_at DESC` index serves
it; `id` only breaks ties, which are rare, so no new index (and no schema change) is needed.
`EXISTS` on `note(item_id, created_at)` is an index probe per row.

**Alternatives considered**: `LIMIT/OFFSET` (the existing `listBySavedAt`; slow deep in the list
and unstable under inserts); loading all 10,000 rows (≈ several MB of objects, slow first paint);
a `note_count` column (schema change, denormalised data to keep correct).

## R2. Live updates while the Library is open

**Decision**: `LibraryFeed.changes` is a flow that emits whenever `content_item` or `note` change
(SQLDelight query listeners, already available through `coroutines-extensions`). On a change the
apps reload down to the first visible item's position (`pagesThrough(cursor)`), so nothing jumps
(FR-004). Anchoring on a position rather than an item id means it still works when that item
was the one removed.

**Rationale**: Re-querying the visible window (≈ 120 rows) is cheap and avoids diffing logic in
the core. Anchoring on a position keeps the place when items are inserted above or the anchor is removed.

**Alternatives considered**: fine-grained change events (insert/update/delete with ids; more core
code for little gain now); polling (wasteful, laggy).

## R3. Pages in each app

**Decision**: **Android** uses Jetpack **Paging 3** (`paging-compose`) with a `PagingSource` over
`LibraryFeed.firstPage`/`pageAfter`, invalidated by `changes`. **iOS** uses a small `LibraryFeedModel`
(`@Observable`) that holds a window of pages and loads the next page when a card near the end
appears.

**Rationale**: Paging 3 is the platform-standard way to feed a lazy grid, with prefetch,
invalidation and state restoration built in. SwiftUI has no equivalent; a 100-line model is
simpler than a third-party dependency.

**Alternatives considered**: a shared KMP paging library (adds a dependency to the core for
something each UI does natively); custom paging on Android (reinvents Paging 3).

## R4. Card layout and adaptive columns

**Decision**: Cards in a lazy **adaptive grid**: one column on phones, more on wider windows, with
a minimum card width of about 320 pt/dp and a maximum of about 480 (Android `LazyVerticalGrid`
with `GridCells.Adaptive`; iOS `LazyVGrid` with `.adaptive`). Each card: a 16:9 picture (length
badge in its corner, progress bar along its bottom edge, unavailable overlay), then the source
icon beside a title of up to 3 lines (longer titles end with an ellipsis; screen readers get the
full title), then one details row ("Podcast · Saved 2 days ago").
Stable keys are item ids; the card has a fixed picture ratio so rows don't shift while pictures
load.

**Rationale**: Matches the clarified layout (artwork-forward cards, more columns on tablets) and
the design references (YouTube, Apple Podcasts/Pocket Casts, Pocket, Apple TV/Netflix). Adaptive
columns cover phones, foldables and tablets in both orientations without per-device code.

**Alternatives considered**: a fixed column count per size class (wastes space on in-between
widths); masonry layouts (cards jump while pictures load, harder to scroll and to read with a
screen reader).

## R5. Pictures: loading and the 100 MB cache

**Decision**: Platform image loaders with their disk cache placed in the core's cache folder:

- **Android**: **Coil 3** with an OkHttp network fetcher, memory cache, and `DiskCache` at
  `<root>/cache/images`, `maxSizeBytes` 100 MB (least recently used evicted first).
- **iOS**: **Nuke** (Swift package, source only) with `DataCache` at `<root>/cache/images`,
  `sizeLimit` 100 MB, and an ephemeral `URLSession` configuration.

Both: only `https` thumbnail addresses are loaded (Constitution X). Both platforms block plain
`http` by default (Android cleartext policy, iOS App Transport Security), so the core rewrites
`http` addresses to `https`; when that fails the card keeps its placeholder. Debug builds allow
plain `http` only to `127.0.0.1`/`localhost`, for the picture tests. Requests send no cookies, no
`Referer`, a neutral user agent and no added headers or identifiers (FR-018, Constitution III
v2.1 "needed for app functionality"); responses over
5 MB or larger than 4,096 px on a side are rejected; pictures are downsampled to the card's size
when decoded; requests start only for cards on screen or one screen ahead (FR-009) and are
cancelled when they scroll away. Before Erase runs, each app cancels picture requests and clears
its loader's memory and disk caches (an in-flight download could otherwise write into the new
empty cache).

**Rationale**: `cache/` is already excluded from backups on both platforms, counted by
`StorageUsageService` and cleared by Erase (feature 001), so FR-009a's storage, erase and backup
rules hold without new code. Coil and Nuke are the maintained standards with LRU disk caches,
request cancellation and downsampling. Nuke is a source-only package (the SwiftPM binary-download
problem seen with Sentry doesn't apply).

**Alternatives considered**: image loading in the shared core with Ktor and an Okio LRU cache
(one implementation, but adds an HTTP client and image decoding to the core; decoding is
platform work anyway); `AsyncImage` + `URLCache` on iOS (no size-controlled disk cache in our
folder, no downsampling); Glide on Android (older, not Compose-first).

## R6. Card colours from pictures, worked out once

**Decision**: When a picture is first decoded, the app downsamples it to at most 128 × 128 pixels
and the core's `CardColors` computes the palettes (`ContentColorEngine.paletteFromImage`) off the
main thread. Results are kept in memory (LRU, 500 entries) and in
`<root>/cache/palettes/<sha256 of picture address>.json`, so each picture is worked out once
(FR-010). Until a picture's colours are known the card uses the colours of its kind's
placeholder (precomputed from the brand palette per kind), then cross-fades to the picture's
colours (no fade under reduced motion).

**Rationale**: Palette extraction (quantise + score) takes a few milliseconds per picture; doing
it once and persisting it means scrolling never waits (FR-010) and returning to the Library is
instant. Files in `cache/` follow the same erase and backup rules as pictures.

**Alternatives considered**: a `palette` column on `content_item` (schema change, ties derived
display data to library rows and their export); recomputing on every display (wasted work and
visible colour pops); tinting from the brand colour only (loses the "content colour" identity the
spec asks for).

## R7. Source and kind: names and icons

**Decision**: The core has a `SourceCatalog` that maps a source key to an icon id and a display
name: `youtube`, `tiktok`, `instagram`, `facebook`, `x`, `threads`, `spotify`, `podcast`, `rss`,
`web`, `local_folder` ("Your files"). Unknown keys map to a generic icon for the item's kind
(`video`, `podcast_episode`, `article`/`link`, `local_media`, and a generic one for unknown
kinds). Icons are MeTime's own monochrome glyphs drawn as SVG in `design/icons/` and converted
like the illustrations (`scripts/convert-illustrations.py` extended), tinted with the card's
on-colour. Display names are localised strings in each app, keyed by icon id.

*Update 2026-12-10*: the brands' own logos replace MeTime's glyphs for YouTube, TikTok,
Instagram, Facebook, X, Threads, Spotify and RSS (`SourceIcon.isBrandLogo`). They are built from
the official logo packs into `design/brands/` (`scripts/build-brand-icons.py`), shown full colour
and untinted at 24 points; the black app-icon tile behind Spotify, TikTok, X and Threads keeps
them visible on dark cards. Podcasts, websites, your files and the generic icons stay MeTime's
glyphs, at 20 points in the same 24-point box. Logo colours are fixed, so the colour engine no
longer guarantees their contrast with the card; YouTube, Facebook and RSS keep their white marks
legible on any card, and the others sit on the black tile.

**Rationale**: One mapping, tested once (Constitution IV); icons as tintable vectors keep contrast
guaranteed by the colour engine. MeTime's own glyphs avoid trademark misuse (spec Assumptions).

**Alternatives considered**: brand logo packs (licensing and brand-guideline constraints, colours
that fight the card tint); text-only source names (the spec asks for icons).

## R8. Length, progress, reading time and saved time

**Decision**: The core turns raw values into display values so both apps agree:

- **Length**: `Duration(seconds)` for media; for articles, `ReadingTime(minutes)` from
  `metadata.word_count` at 225 words a minute, rounded to the nearest minute, minimum 1; none
  otherwise. Negative or absurd values (> 100 h) show no length.
- **Progress**: `None` (unplayed), `Partial(fraction)` with the fraction clamped to 0–1 (and
  `Partial(unknown)` when the length is unknown), or `Finished`.
- **Saved time**: a `SavedAgo` value: `JustNow` (< 1 min), `Minutes(n)`, `Hours(n)`, `Days(n)`
  (< 7 days), then `Date(instant)`; future times (clock changes) count as `JustNow`. Each app
  formats it in the user's locale ("Saved 2 days ago", "Saved 12 Nov") and refreshes the
  labels once a minute while the Library is visible.

**Rationale**: Clamping and fall-backs live in one tested place (spec edge cases: progress over
length, negative length). Formatting stays native so it's correctly localised.

**Alternatives considered**: formatting strings in the core (no native localisation);
`ReadingTime` at 200 or 250 wpm (225 is a common middle value; the spec allows 200–250).

## R9. Unavailable items

**Decision**: `availability = unavailable` shows a dimmed card with an "Unavailable" label on the
picture. Tapping it opens a short dialog with a reason by kind: "This file is no longer in its
folder" (`local_media`) or "This item was removed from where it was saved" (others), and an OK
button (FR-014). Available items have no tap action in this iteration (FR-013).

**Rationale**: The data model has no reason column; the kind gives the right reason for the two
cases that exist. Plain dialogs are accessible on both platforms.

**Alternatives considered**: storing a reason (schema change for two fixed messages); a toast or
snackbar (easy to miss, Constitution XI).

## R10. Keeping the scroll position

**Decision**: Android keeps the grid's state (and the Paging flow) in a holder scoped to the
session, outside the Library composable, so switching areas and back restores it (FR-012). iOS's
`TabView` keeps the Library tab alive; its `ScrollPosition` lives in the feed model.

**Rationale**: Both keep position across area switches without persisting anything (persistence
across restarts is out of scope, spec Assumptions).

## R11. Errors while reading

**Decision**: A page that fails with a storage or corruption error keeps the items already shown
and shows a banner at the top: "Some of your library couldn't be loaded" with Try again. A failure
on the first page shows a full-screen message with Try again. Errors are logged by type only.

**Rationale**: Constitution XI (no silent failures) and the spec's edge case; keeps the user's
place.

## R12. Sample data for testing and demos

**Decision**: The debug sample library (10,000 items) is regenerated with a realistic mix: every
kind and every known source (plus unknown ones), unplayed / in-progress / finished states,
some items with notes, a few unavailable items, some articles with `word_count`, titles of
varying length including right-to-left and mixed-script titles, and identical `saved_at` pairs.
About a third of items have pictures. In debug builds those pictures are 24 bundled, licence-free
images addressed as `metime-sample://<name>`; a debug-only image fetcher on each platform resolves
that scheme from the app bundle, so the sample never touches the network. UI tests that check
network behaviour use a local test server for `http` pictures.

**Rationale**: The Library can only be tested against data with the variety the spec describes.
Bundled sample pictures keep demos and tests offline and deterministic, and the custom scheme is
compiled out of release builds (invariant 15).

**Alternatives considered**: real web image addresses in the sample (network in tests, flaky,
privacy); generated gradient pictures (don't exercise the colour engine on real artwork).

## R13. Performance measurement

**Decision**: Android Macrobenchmark `LibraryScrollBenchmark` (fling through the 10,000-item
sample; `FrameTimingMetric`, target ≤ 1 % dropped frames, i.e. frames that miss their deadline,
SC-002) and time to first page from
opening the Library (trace section, SC-001). iOS `XCTOSSignpostMetric.scrollingAndDecelerationMetric`
for scroll hitches and a signpost for time to first page. Both use the sample library with its
bundled pictures.

**Rationale**: Reuses the benchmark build type and module from feature 001 (T103/T104).
