# Research: Save from other apps, and delete items

**Feature**: [spec.md](./spec.md) | **Plan**: [plan.md](./plan.md)

Each entry: the decision, why, and what else was considered. R-numbers are referenced from the
plan, data model, contracts and (later) tasks.

## R1. One capture path in the shared core, with a durable inbox in front of it

**Decision**: Every share goes through the same core code on both platforms:

1. The platform entry point (Android share activity, iOS Share Extension) turns the platform's
   share into a `SharePayload` (the shared text, the shared URL if the platform gives one
   separately, subject/title, and the reported sharing app when there is one).
2. `CaptureInbox.write(payload)` writes it as one small JSON file to `<root>/inbox/<uuid>.json`
   (temporary file, fsync, atomic rename). From this moment the share is durable on the device
   (Constitution II: persisted before anything else).
3. `CaptureService.apply(entry)` runs in one library transaction: parse and normalise the link
   (R3), recognise source and kind (R4), identify the sharing app (R8), find a live duplicate
   (R5), insert a new item or bump the existing one, add a `saved` history event, and queue a
   details lookup (R6). On commit the inbox file is deleted.
4. The confirmation shows the outcome of `apply`: Saved, Item was already in MeTime, or a failure.
   If `apply` hasn't finished within a deadline (700 ms after the share arrives), or the library
   can't be opened right now (being migrated, repaired or erased, or newer than this app), the
   confirmation says **Saved**, because the share is safely in the inbox, and the app applies it
   at its next start or wake-up (`CaptureService.drainInbox()`).

`apply` is idempotent: the inbox entry's UUID is stored as the `saved` event's id, so applying an
entry twice (crash between commit and file delete) finds the event and only deletes the file.

**Rationale**: The inbox gives an all-or-nothing, crash-safe save that never depends on the
library being openable in that moment (spec FR-007, edge case "Library unavailable"), and lets
the iOS extension, which can be killed at any time under its memory limit, hand over safely. The
transaction keeps duplicates and history consistent (SC-003). Keeping the logic in the core gives
parity (Constitution IV) and test-first coverage (Constitution V).

**Alternatives considered**:

- *Write straight to the library, no inbox*: a share arriving while the library is being migrated
  or repaired would have to fail or wait past the 1-second budget.
- *Inbox only, apply later in the app*: simplest for the extension, but it couldn't say "Item was
  already in MeTime" and the Library open in split view wouldn't update until the app woke.

## R2. Platform entry points and the confirmation

**Android**: a `ShareActivity` in the app process with an `ACTION_SEND` filter for `text/plain`
(links arrive as text; browsers also set `EXTRA_SUBJECT` to the page title). It has no visible
UI of its own (translucent, no animation), reads the intent, calls the core through the running
`AppSession` (starting it if needed, so first launch still happens without extra steps), and
`finish()`es as soon as the outcome is known, returning the user to the sharing app.

- Saved / Item was already in MeTime: a system `Toast`. It is Android's own idiom for a brief,
  non-interactive confirmation that outlives the activity, is announced by TalkBack, and is
  limited to two lines on Android 12+, which these short messages fit.
- Failure: the message can be longer, so it shows as a small card at the bottom of the
  translucent activity (Material 3 surface, no buttons, no scrim) that closes by itself after
  `AccessibilityManager.getRecommendedTimeoutMillis(6000, FLAG_CONTENT_TEXT)` and is announced
  with a live region. Tapping outside closes it early.

**iOS**: a Share Extension target (`MeTimeShare`) with a custom SwiftUI view, not the
`SLComposeServiceViewController` compose sheet, because the spec wants no extra step (FR-002).
Activation rule: one web URL, or text (so "text with a link" shares work), declared with
`NSExtensionActivationSupportsWebURLWithMaxCount = 1` and `NSExtensionActivationSupportsText`.
The view is a compact Liquid Glass card at the bottom of the screen with a checkmark and the
message, posted as a VoiceOver announcement; it calls `completeRequest` after 0.8 s for Saved and
Item was already in MeTime. Failures stay for the accessibility-scaled time (6 s, longer with
VoiceOver running or at accessibility text sizes) and can be dismissed by tapping. Reduce Motion
swaps the slide for a fade.

**Rationale**: FR-006a asks for each platform's own idiom, no buttons, self-closing, as little
disruption as possible. Both are within the 1-second confirmation budget (SC-001).

**Alternatives considered**: a Snackbar on Android (needs a visible activity that stays open);
the iOS compose sheet (adds a Post tap); a notification on either platform (persistent and
needs notification permission).

## R3. Link extraction and normalisation (core, pure Kotlin)

**Decision**: `ShareParser` takes the first `http`/`https` link in the shared URL field, else in
the shared text (FR-003). Links are validated (absolute, http/https, host present, no
credentials, at most 2,048 characters) and normalised:

- lower-case scheme and host; `http` kept as shared (upgraded only when fetching, R6); fragment
  removed; trailing `/` on an empty path removed;
- tracking-only query parameters removed: `utm_*`, `fbclid`, `gclid`, `dclid`, `msclkid`,
  `mc_cid`, `mc_eid`, `igsh`, `igshid`, `si` (YouTube and Spotify share ids), `feature=share`,
  `ref_src`, `ref_url`, `s` and `t` on X post links, `_branch_match_id`; the list lives in one
  table in the core with tests per entry;
- known **outgoing-link wrappers** unwrapped on the device when the real link is a readable query
  parameter (FR-026): `l.facebook.com/l.php?u=`, `lm.facebook.com`, `l.instagram.com/?u=`,
  `l.threads.net/?u=`, `www.google.com/url?q=|url=`, `out.reddit.com/…?url=`. Wrappers whose
  target isn't in the link (for example `t.co`) are saved as shared and resolved by the details
  lookup's redirects (R6), which only follows the link the user shared.

Everything else in the shared text becomes `shared_text` (FR-003), trimmed to 10,000 characters.
The initial title is the shared subject/title, else the first line of shared text that isn't the
link (if it looks like a title: 3–300 characters), else a readable address (`host/path`,
decoded, `www.` dropped), trimmed to 500 characters (FR-009).

**Rationale**: Normalisation removes tracking data and is the basis for duplicate detection
(FR-011). Pure functions are easy to test first and identical on both platforms.

## R4. Source and kind recognition, and the identity key

**Decision**: `SourceRecognizer` maps a normalised link to `(source, kind, identityKey)`:

| Source | Hosts | Kind | Identity key |
|--------|-------|------|--------------|
| YouTube | `youtube.com`, `m.`, `music.`, `youtu.be` | video | `youtube:<videoId>` from `watch?v=`, `youtu.be/`, `/shorts/`, `/live/`, `/embed/` |
| YouTube playlist | same hosts, `/playlist?list=` (no `v=`) | playlist | `youtube:playlist:<listId>` (added after 005; `watch?v=…&list=…` stays a video) |
| TikTok | `tiktok.com`, `m.`, `vm.`, `vt.` | video | `tiktok:<id>` from `/@user/video/<id>`; short links keep the normalised link until resolved |
| Instagram | `instagram.com` | video for `/reel/`, `/reels/`; link for `/p/` | `instagram:<code>` |
| Facebook | `facebook.com`, `m.`, `fb.watch` | video for `/watch`, `/reel/`, `/videos/`, `/share/r/`, `/share/v/`, `fb.watch`; link otherwise (including `/share/p/`) | `facebook:video:<id>` where present, else the normalised link (`/share/…` links resolve on lookup) |
| X | `x.com`, `twitter.com`, `mobile.` | link | `x:<statusId>` |
| Threads | `threads.net`, `threads.com` | link | `threads:<code>` |
| Spotify | `open.spotify.com` (incl. `/intl-xx/`), `spotify.link` | podcast episode for `/episode/`, link otherwise | `spotify:<type>:<id>` |
| Podcasts | `podcasts.apple.com` with `?i=`, `overcast.fm`, `pca.st`, `castbox.fm`, `pocketcasts.com` | podcast episode | `applepodcasts:<episodeId>`, else the normalised link |
| RSS | path ending `.rss`, `.atom`, `/feed`, `.xml` with `feed` in the path | link | the normalised link |
| Web | anything else | link (becomes article when the lookup finds an article, R6) | the normalised link |

The identity key is stored on the item (`identity_key`) and is unique among live items (R9).
When the lookup resolves a short or wrapped link to its final address (R6), the key is
recomputed; if another live item already has it, the two are merged (R5).

**Rationale**: Covers every source in the spec's table and FR-027. Short and alternative forms of
the same thing map to one key without the network. Stored source values stay free text
(Constitution: new sources don't change the schema).

## R5. Duplicates and merging

**Decision**:

- *At capture*: a live item with the same `identity_key` is the duplicate. It is bumped:
  `saved_at` set to now, new shared text appended (separated, de-duplicated, within the limit),
  a new `saved` event recorded (spec clarification: a repeat share counts as another save), and
  the outcome is `AlreadySaved`. Items marked as deleted never match (FR-032).
- *After a lookup resolves a short link* to a key another live item already has: the older item
  is kept (it may have progress and notes). The newer item's history events and shared text move
  to it, its `saved_at` becomes the later of the two, and the newer row is removed in the same
  transaction. This is a merge of a duplicate the app created, not a user delete, so it isn't
  marked as deleted and nothing is lost (Constitution I, invariant 6).

**Rationale**: SC-003 (never more than one item per share) and FR-011/FR-012. Merging only ever
removes the row created moments earlier by the same pipeline.

## R6. Details lookup: what is fetched, where, and how

**Decision**: A core `DetailsLookupService` decides *what* to fetch and parses the answer; each
app's `DetailsFetcher` adapter only performs the request (Constitution VIII). Details come from
up to four places, in this order (spec FR-015, Constitution III v2.2.0); each step fills only
what earlier steps didn't:

1. **What the sharing app handed over** (no request; research R6a).
2. **The source's public details service or embed page** for the item:

   | Source | Request | Gives |
   |--------|---------|-------|
   | YouTube | `https://www.youtube.com/oembed?url=…&format=json` | title, picture, channel |
   | TikTok | `https://www.tiktok.com/oembed?url=…` | title, picture, author |
   | Spotify | `https://open.spotify.com/oembed?url=…` | title, picture |
   | Instagram | `https://www.instagram.com/p/<code>/embed/captioned/` (reels: `/reel/<code>/…`) | picture, caption, author |
   | Facebook | `https://www.facebook.com/plugins/post.php?href=…` (videos: `/plugins/video.php?href=…`) | picture, text, author (public posts only) |
   | X | `https://cdn.syndication.twimg.com/tweet-result?id=<id>&token=<t>&lang=<lang>`, the address X's own embed widget uses; `<t>` is derived from the id the same way the widget does | text, photos, video poster, author |
   | Threads | `https://www.threads.com/@<user>/post/<code>/embed` | picture, text, author |

   The embed addresses are undocumented and can change (spec Assumptions); each has saved
   fixtures, and the app matrix (quickstart scenario 7) confirms them on real devices before
   release. A source whose embed page stops working falls through to step 3.
3. **The operating system's link-preview service** (iOS only; research R6b).
4. **The item's own page** (https; `http` upgraded to https, falling back to the shared `http`
   address only if the site has no https). For Instagram, Facebook, X and Threads this usually
   yields only a login page, so it's tried last and once.

When none yields a picture the lookup ends as `done` with what it has (FR-017a).

**Keeping what's found** (FR-015b): every detail found is written to the item at once, and the
item's picture is downloaded once, resized (≤ 1,280 px), re-encoded and kept in
`<root>/pictures/` as item data, for every source alike. This also covers picture addresses that
expire (Meta and TikTok CDNs sign theirs) and pictures from embed pages or the system preview,
which may not be fetchable again. Items already in the library before this feature get their
picture kept the first time their card is shown: the Library's picture loader, which fetches it
for the on-screen card anyway, hands the bytes to the core to keep. No bulk download runs after
the upgrade (Constitution III: requests only when the feature needs them). Cost: about 0.5–1.5 GB for a 10,000-item library, shown in Storage.
Keeping only pictures whose addresses expire was considered and rejected as a premature storage
optimisation that made sources behave differently.

**Known gap**: YouTube's oEmbed has no length, so YouTube cards show no length badge in this
feature (accepted; the future MeTime embed service in `docs/roadmap.md` can add it).

**Alternatives considered**: fetching YouTube watch pages (large, and cookie-less requests in the
EU get a consent page); an HTML library such as Ksoup (a new core dependency for what a small
scanner covers); identifying as another company's preview robot (impersonation, and against the
neutral user agent rule); third-party preview services such as Iframely or Microlink (send links
to another company; not allowed by Constitution III); a MeTime embed service with official API
keys (needs a server and an amendment; recorded as a roadmap TODO).

## R6a. Details the sharing app hands over

**Decision**: the entry points pass any preview the sharing app included to the core with the
payload:

- **Android**: since Android 10 the sharesheet shows a preview that sending apps supply as
  `Intent.clipData` (an image `content://` URI granted with `FLAG_GRANT_READ_URI_PERMISSION`) and
  `EXTRA_TITLE`. `ShareActivity` reads the image while it holds the grant.
- **iOS**: the extension's URL attachment can carry the host app's preview:
  `NSItemProvider.loadPreviewImage(options:)` (and a `LPLinkMetadata` object when the host app
  provided one through its activity items, which gives title and image).

The picture is decoded with a pixel limit, reduced to card size (≤ 1,280 px on the long side,
JPEG/HEIC), and stored in `<root>/pictures/<itemId>.jpg` (data-model.md), inside the 700 ms
capture deadline; if it doesn't fit, it's skipped (FR-015a). Which apps supply a preview is
recorded in the app matrix; many don't.

**Rationale**: no request at all, and the sharing app already chose what to show.

## R6b. The operating system's link-preview service (iOS)

**Decision**: on iOS, step 3 uses `LPMetadataProvider` (LinkPresentation) in the app process
(foreground runner and `BGAppRefreshTask`), given only the item's link, with a 10 s timeout. It
returns title and picture (`imageProvider`, else `iconProvider` is ignored as too small). It runs
only when steps 1–2 left the title or picture missing. It isn't used in the extension (it takes
seconds and the extension closes after the confirmation).

Android has no system link-preview service, so Android skips step 3 (spec Assumptions, documented
platform difference).

**Rationale**: the system service often gets pictures for sites that restrict their pages, at no
cost to the user's privacy beyond the request to the content's own site that Constitution III
v2.2.0 allows. MeTime passes nothing but the link and can't add identifiers to it.

## R7. Running lookups in the background on each platform

**Decision** (spec clarification: start straight away even if MeTime isn't open):

- **Android**: WorkManager. After `apply`, the app enqueues unique work `details-lookup`
  (`ExistingWorkPolicy.KEEP`, `NetworkType.CONNECTED`). The worker asks the core for due lookups
  and runs them one by one through the OkHttp fetcher, then, if more are pending, re-enqueues
  itself with an initial delay of `nextLookupAt - now`. The app also drains due lookups when it
  starts. Data Saver is respected by WorkManager's network constraint (`NOT_ROAMING` is not
  required).
- **iOS**:
  - *First attempt from the extension*: after `apply`, the extension hands the first request to a
    **background `URLSession`** (`sharedContainerIdentifier` = the App Group) as a download task.
    The system performs it after the extension has closed and launches MeTime in the background
    when it completes (`application(_:handleEventsForBackgroundURLSession:)` via an app-delegate
    adaptor). The app passes the downloaded bytes to the core. It's used for step 2 (oEmbed and
    embed pages) and step 4 (the item's own page), so websites fill in too without MeTime being
    opened (SC-004), and then for the kept-picture download. A background download can't be
    capped or inspected mid-stream, so: links whose path ends in a known media or document
    extension (`.mp4`, `.mov`, `.mp3`, `.m4a`, `.pdf`, `.zip`, …) are not sent to the background
    session (they wait for the foreground runner, which can stop at the headers); the task declares
    its expected size (`countOfBytesClientExpectsToReceive`) so the system can schedule it; and the
    downloaded file is size- and type-checked before parsing, an oversized or non-text file being
    deleted unread. Step 3 (system link preview) can't run in a background download and waits for
    the next two paths.
  - *Retries, link previews and web pages*: a `BGAppRefreshTask` (`app.metime.details-lookup`)
    scheduled for the next due lookup, which runs due lookups with an ordinary capped
    `URLSession` and `LPMetadataProvider` (R6b).
  - *While MeTime is open*: due lookups run as soon as they're due.
- Lookups never run without a connection (FR-017): Android via the constraint; iOS checks
  `NWPathMonitor` before starting and treats "no connection" as "not attempted" (no attempt is
  used up).

**Rationale**: Meets SC-004 for oEmbed sources without the app being opened, and SC-005 when it
is. Both are the platform-recommended mechanisms; iOS background time is best effort (spec
Assumptions).

**Alternatives considered**: doing the lookup inside the iOS extension before closing (blocks the
confirmation, extensions are killed after `completeRequest`); a silent push (needs a server).

## R8. Identifying the sharing app

**Decision**: `SharingAppDetector` in the core takes the reported app (if any), the link and the
shared text, and returns `(appKey, basis)` with basis `reported`, `inferred` or `unknown`
(FR-027a):

1. **Reported** (Android): `Activity.getReferrer()` (the system sets it to the sending app's
   package for share intents) and `ShareCompat.IntentReader.callingPackage`
   (`EXTRA_CALLING_PACKAGE`). Package names map to app keys through a table
   (`com.google.android.youtube` → `youtube`, `com.zhiliaoapp.musically` → `tiktok`,
   `com.instagram.android`, `com.facebook.katana`, `com.twitter.android` → `x`,
   `com.instagram.barcelona` → `threads`, `com.spotify.music`, `com.android.chrome` → `chrome`,
   `org.mozilla.firefox`, `com.microsoft.emmx` → `edge`, `com.sec.android.app.sbrowser` →
   `samsung-internet`, `com.whatsapp`, `org.telegram.messenger`, …). An unmapped package is
   stored as `android:<package>`. MeTime's own package and the system chooser are ignored.
2. **Inferred**: recognisable share text (for example TikTok's and Spotify's share sentences) or,
   failing that, the link's source (a YouTube link suggests the YouTube app).
3. **Unknown** otherwise (for example a generic web link on iOS).

iOS has no public API for the host app of a Share Extension, so iOS is always inferred or
unknown (spec Assumptions). The detector runs inside `apply` with no I/O (FR-027b).

## R9. Schema version 2

**Decision**: one migration (`1.sqm`, library version 1 → 2), details in
[data-model.md](./data-model.md):

- `content_item` gains `deleted_at`, `identity_key`, `shared_text`, `shared_from_app`,
  `shared_from_basis`.
- The unique index on `url` is replaced by a unique index on `identity_key` among live items
  (`WHERE deleted_at IS NULL AND identity_key IS NOT NULL`), so a deleted item's link can be saved
  again (FR-032) while live duplicates stay impossible.
- New table `details_lookup` (one row per item with a lookup pending: attempts, next attempt
  time, last outcome).
- The migration fills `identity_key` with the existing `url`. On first start after the upgrade,
  `IdentityBackfill` recomputes keys with `SourceRecognizer` in batches; where two existing items
  would get the same key, the later one keeps its plain-link key (no merge, nothing lost) and the
  count is logged.
- Fixture `library-v2.db` is added and `library-v1.db` keeps testing the upgrade (invariant 3).

**Rationale**: marks instead of deletes (spec clarifications), and keeps uniqueness enforced by
the database rather than by code alone.

## R10. Deleting, undo, and what stays

**Decision**: `LibraryItems.delete(id)` sets `deleted_at` (one write; the item is hidden from the
feed, item counts, playlists' visible entries and export items at once) and cancels its pending
lookup. `undoDelete(id)` clears it and, if the item's details or picture were still pending,
queues the lookup again (due now). Nothing else changes: notes, playlist entries, history and
details stay (spec: keep deleted items complete). Because the delete is a single write, "the undo
offer ends" and "the app closes during the offer" need no extra step: the item simply stays
marked (FR-030). Insights (later) count deleted items' history; permanent removal is the
Insights feature's TODO (FR-037, `docs/roadmap.md`).

- **Android**: long press on a card opens a Material 3 dropdown menu with Delete; Delete is also
  a TalkBack custom action. A Snackbar with Undo (duration: the accessibility recommended
  timeout for 10 s) follows; several deletes queue as separate Snackbars, each undoing its own
  item. No swipe: swiping isn't a Material convention for grid cards.
- **iOS**: `.contextMenu` with a destructive Delete, and an `accessibilityAction(named:)`. Undo
  appears as a small glass capsule at the bottom with Undo (6 s, extended while VoiceOver is
  running), and also registers with the scene's `UndoManager` so shake-to-undo works. No swipe:
  swipe actions belong to `List`, not grids.

**Rationale**: matches FR-028–FR-033 with the least state: no timers in the data layer, nothing
to finish at app close.

## R11. Cross-process updates on iOS and concurrency

**Decision**:

- The library is already in the App Group container in WAL mode (feature 001 research). Both the
  app and the extension set `PRAGMA busy_timeout = 2000` so short write overlaps wait instead of
  failing. The extension opens the library with `CaptureCore`, a small entry point that skips
  integrity checks, repair and migration: if the stored schema version isn't the app's version,
  or opening fails, it leaves the share in the inbox (R1).
- After a commit (or inbox write), the extension posts a Darwin notification
  `app.metime.library-changed`. The app observes it and calls `core.libraryChangedElsewhere()`,
  which drains the inbox and makes `LibraryFeed.changes` emit (SQLDelight only notifies writes
  made in its own process). The app also does this when it becomes active.
- On Android the share activity runs in the app process and uses the session's single-threaded
  library dispatcher (invariant 17), so no cross-process work is needed.

## R12. Testing the share entry points

**Decision**:

- **Core** (test-first): `ShareParser`, normalisation table, wrappers, `SourceRecognizer`,
  `SharingAppDetector`, `CaptureService` (new, duplicate, bump, deleted-not-matched, idempotent
  apply, inbox drain, failure injection between steps for SC-003), merge, `DetailsParser` (fixtures
  of saved oEmbed JSON and HTML pages for each source in the table, hostile inputs), retry
  schedule, delete/undo, feed and export filtering, migration fixture.
- **Android**: instrumented tests that send `ACTION_SEND` intents (bare link, link + subject, text
  with link, no link) to `ShareActivity` and check the library and the Toast; WorkManager test
  driver with MockWebServer for lookups; Compose tests for delete, Undo and accessibility actions;
  no-network test with a share (only the lookup host is contacted).
- **iOS**: the extension's view model is tested with Swift Testing against a real core in a temp
  App Group folder; an XCUITest shares from Safari to MeTime and finds the item in the Library
  (Constitution V); lookups against a local test server; XCUITest for delete and Undo.
- **App matrix** (SC-009, SC-009a): a manual checklist in quickstart.md, run on both platforms
  with the current store versions of each app in User Story 4, recording what each app actually
  sends, which also feeds new parser fixtures.
