# MeTime architecture

Kept current with the code (task T106). The original design is in
`specs/001-app-core-settings/plan.md` and `research.md`; the API between the apps and the core is
`specs/001-app-core-settings/contracts/shared-core-api.md`.

## Overview

MeTime is two native apps on one shared core:

- **iosApp**: SwiftUI, iOS/iPadOS 26+, Liquid Glass. `project.yml` (XcodeGen) is the source of
  truth for the Xcode project.
- **androidApp**: Jetpack Compose with Material 3 Expressive, Android 13+ (API 33).
- **shared**: Kotlin Multiplatform (`app.metime.core`). Compiles to an Android library and the
  `MeTimeCore` XCFramework; SKIE exposes flows, suspend functions and sealed types to Swift.

```text
SwiftUI app ─┐                              ┌─ Compose app
             └──> AppCore (composition root) <┘
                  library · settings · navigation · export · erase
                  colour engine · storage usage · diagnostics controller
                  ── PlatformServices (files, clock, free space, drivers, diagnostics bridge)
```

The UIs only call `AppCore`. They never touch the database, files or the diagnostics SDK
directly (Constitution VIII).

## Modules in the core

| Package | What it does |
|---------|--------------|
| `library` | Opens, checks (`quick_check`), repairs, migrates and quarantines the SQLite library (`LibraryOpener`, `LibraryRepairer`, `TolerantReader`, `LibraryMigrator`, `QuarantineManager`). |
| `settings` | Typed settings stored in the library (`SettingsRepository`); consent fails closed. |
| `navigation` | The last area and the 24-hour rule (`NavigationStateStore`). |
| `export` | Streaming JSON export and "export what can be read" (`ExportService`, `DatabaseSource`, `SalvageSource`); format in `docs/export-format.md`. |
| `erase` | Resumable erase of everything in app storage (`EraseService`). |
| `color` | Palettes from artwork or a seed with guaranteed WCAG AA contrast (`ContentColorEngine`, `Contrast`). |
| `storage` | Storage used by MeTime (`StorageUsageService`). |
| `diagnostics` | Starts and stops opt-in diagnostics to match the settings, and scrubs every event (`DiagnosticsController`, `DiagnosticsScrubber`). |
| `capture` | Feature 003: saving shared links. `ShareParser` (finds and normalises the link, unwraps outgoing-link wrappers with `Wrappers`), `SourceRecognizer` (source, kind and identity key), `SharingAppDetector`, the durable `CaptureInbox`, `CaptureService` (inbox first, then one transaction; repeat shares bump), `CaptureCore` (the iOS Share Extension's small entry point), `IdentityBackfill`. |
| `lookup` | Feature 003: details lookups (`LookupPlanner` plans the steps, `DetailsLookupService` runs the queue with leases and `RetrySchedule`, `DetailsParser`/`Html` parse untrusted pages linearly, `LookupStore`, `KeptPictures` keeps each item's picture in `pictures/`, `DuplicateMerge` merges a short link into an item already saved). The apps only fetch, exactly as `contracts/details-lookup.md` says. |
| `feed` | The Library's pages and changes (`LibraryFeed`), and adding, deleting and undoing items (`LibraryItems`; deleting only marks the item). |
| `shows` | Feature 005: podcasts and blogs followed through their feeds. `Shows` (add, read a show and its episodes, open an episode), `FeedChecks` (when shows are checked and the fetch loop's queue), `FeedParser` with `FeedTree`/`FeedFormats` (RSS, Atom, iTunes tags; no DTDs, linear scans), `FeedMerge` (one transaction per check), `FeedContentSanitizer` and `ReaderTemplate` (the reader's page), `ReadingSession`, `AuthChallenge` (Basic and Digest answers), `AppleLookup`, `ShowsRepository`. The apps only fetch, as `contracts/feed-fetch.md` says. |
| `listen` | Feature 005: playing episodes. `Listening.play` plans playback (`PlayPlan`), `ListeningSession` turns the player's facts into progress, finished and time spent, with `ListeningRules`. |
| `platform` | Interfaces each app implements: files and locations, clock, free space, database drivers, backup exclusion, diagnostics bridge. |

All database work runs on one library thread inside `AppCore`; callers never block on it.

## Saving from other apps (feature 003)

```text
Share sheet ─> Android ShareActivity / iOS Share Extension (CaptureCore)
                 │  SharePayload (link, text, subject, reported app, preview)
                 v
           CaptureService.capture ── inbox/<id>.json (durable first) ──> apply: one transaction
                 │                                                     (item + saved event + lookup row)
                 └─ Saved / AlreadySaved / Queued (≤ 0.7 s) ─> confirmation
           Library open? ─ the feed re-reads (same process: query notifications;
                           iOS extension: Darwin notification → AppCore.libraryChangedElsewhere)
           Lookups: DetailsLookupService.due ─> the app's fetcher (OkHttp / URLSession, or the iOS
                    extension's background download) ─> complete: details + kept picture, retries
```

- **Inbox first.** A share is written to `inbox/` before anything else, so a share is never lost:
  a library that's closed, busy, full or being repaired leaves it waiting (`Queued`), and the app
  applies it at its next start or return (`drainInbox`). Applying is idempotent (the saved event
  carries the entry's id); an entry that keeps failing is set aside in `quarantine/inbox/` and the
  Library says so.
- **One library, two processes (iOS).** The extension opens the library only at the current
  schema, under a shared `flock` (`FileLibraryLock`); the app takes it exclusively to open, repair,
  migrate or erase, waiting at most 5 s. The extension lets go as soon as its save (and a quick first
  lookup) is done.
- **Lookups** run only online (Android: a `CONNECTED` WorkManager constraint; iOS:
  `ConnectionMonitor`), are leased while running, and being offline never uses up an attempt.
- **Deleting** marks the item (`deleted_at`); it's hidden from the feed, counts, playlists and the
  export's items at once, keeps its history for Insights, and Undo restores it exactly.

## Opening items (feature 004)

Tapping a card asks the core how to open the item (`AppCore.opener`, `ItemOpener`). The core picks
the viewer from the item's **source profile** (`core/open/sources/`, one object per source,
registered in `SourceProfiles.all`) and returns a `ViewerPlan`:

- `InAppBrowser(url, app)`: the platform's own in-app browser (Android Custom Tabs,
  iOS `SFSafariViewController`), with "Open in <app>" when that app is installed.
- `Embedded(page, …)`: MeTime's **embed viewer**, a locked-down web view that loads a page the core
  built (`EmbedPage`), with the app ID as its origin, and forwards the page's messages
  (contracts/embed-bridge.md) to the core.
- `NotOpenable(reason)`: a message.

Each opening is a `ViewingSession`: the viewer reports only facts (shown, hidden, player messages,
closed) and the core turns them into "opened", "time spent" (time on screen, estimated) and
"finished" events, progress and state. The apps' two viewers never name a source, so most new
sources need no app code. Review invariant 22 lists the viewers' rules, research R11 YouTube's.

```text
card tap ─► OpenCoordinator (app) ─► ItemOpener.open ─► SourceProfile.viewerFor ─► ViewerPlan
                │                         │ records "opened"
                ▼                         ▼
   InAppBrowser / EmbedViewer ──shown/hidden/messages/close──► ViewingSession ─► LibraryItems rows
```

## Podcasts and blogs (feature 005)

A show is a library item of kind `show` with a `feed_show` row; its episodes are `feed_episode`
rows (data-model.md). The core plans every request; the app's fetch loop (`FeedCheckRunner` on iOS)
runs `FeedChecks.next` → fetch (`FeedFetcher`) → `FeedChecks.complete`, at most four at once.

```text
add / share ─► Shows.add, CaptureService ─► show item + feed_show (pending)
                                        ▼
show opened / pull to refresh / Library card stale (4 h) ─► FeedChecks queue ─► FeedFetch
   app fetcher (https, no cookies, credentials only after a 401 from the feed's host) ─► FeedResponse
                                        ▼
FeedChecks.complete ─► FeedParser ─► FeedMerge (one transaction) ─► counts ─► Library and show screen
play ─► Listening.play ─► PlayPlan ─► the app's player ─► ListeningSession (progress, finished, time)
post ─► Shows.openEpisode ─► ReaderTemplate page ─► reader web view ─► ReadingSession
```

- **Credentials** live in the platform's secure store behind `CredentialStore` (iOS
  `KeychainCredentialStore` over the app's `Keychain`), keyed by the show's id, on this device
  only. The core builds the `Authorization` header (`AuthChallenge`); the player answers its own
  challenges for the feed's host (`AuthenticatingLoader` on iOS).
- **Shared shows**: a feed address or an Apple Podcasts show link shared to MeTime is saved at once
  as a pending show; its first check asks Apple's lookup for the feed when needed, then reads it.
- Review invariant 23 lists the rules for feed requests and credentials.

## Playlists (feature 006)

A playlist is a `playlist` row. Its entries are `playlist_entry` rows, and each entry points at a
Library item (`item_id`) or a show's episode (`episode_id`) (data-model.md). `Playlists` is the
API: make, rename, delete, add, move, remove, each with Undo where the spec asks. Underneath it,
`PlaylistsRepository` does the writes. An entry is visible while its item, or its episode's show,
isn't deleted. Hidden entries keep their place and come back on Undo.

```text
Library card / episode row / share card ─► Playlists.add ─► playlist_entry (next position)
playlist screen ─► entries (pages of 100) ─► move / remove (Undo) ─► positions stay unique
Play ─► PlaylistPlayback.play ─► PlaylistQueue picks the entry ─► EntryClassifier: Listen /
   Watch / OpenAndWait / Unavailable ─► PlayThrough (state flow, one at a time, startId per start)
app runner (PlaylistRunner on Android) ─► player / embed viewer / opener / reader
ends, failures, Next, Previous, hand-offs, foreground ─► PlaylistPlayback ─► next PlayThrough
```

- **One play-through at a time**, in memory. Stopping keeps the place (`resume_entry_id`) for
  Continue. Opening anything outside the playlist stops it (`beforeOpen` hooks).
- **The app only carries out steps.** Each new `startId` is carried out once. On Android the
  runner belongs to the app session, not to a screen, so audio goes on with the screen locked. A
  video or page waits for MeTime to be in front (`WaitingInBackground`).
- **Shares**: "Add to playlist" on the saved card adds the item at once. For a share still
  queued, the choice is stored in the inbox entry and applied with it (`CaptureInbox.choosePlaylists`).
- **Export** writes `entries` in order, plus `itemIds` for older readers. Deleted playlists
  aren't exported (`docs/export-format.md`).
- Review invariant 24 lists the playlist rules.

## Startup

`AppCore.start()` runs the startup steps in order, then opens the library:

1. Finish an interrupted erase (the `erase-pending` marker).
2. Delete temporary files left by an interrupted export.
3. Open the library: finish an interrupted repair, check integrity, repair into a fresh file if
   damaged (keeping the damaged copy in `quarantine/`), back up and migrate if the schema is old.
4. Apply the stored privacy settings to diagnostics, then return a `StartupState`: `Ready`,
   `ReadyLowStorage`, `LibraryRecovered`, `MigrationFailed` or `RepairNeedsSpace`.

Unexpected errors propagate, and each app shows "MeTime couldn't start" with Try again.

## Each app

| | Android | iOS |
|-|---------|-----|
| Composition | `MeTimeApplication` holds the session (`AppSession`) and restarts the core serially | `AppModel` holds the core and serializes restarts and erase |
| Shell | `MeTimeShell`: `NavigationSuiteScaffold`, bar / rail / drawer by window size | `ShellView`: `TabView` with `.sidebarAdaptable`, sidebar first on iPad |
| Theme | `theme/` maps the colour engine's palettes onto Material 3 | `Theme/` maps them to SwiftUI colours and tint |
| Tokens | Generated `Tokens.kt` | Generated `Tokens.swift` |
| Diagnostics | `SentryBridge` (Sentry auto-start removed from the manifest) | `SentryBridge` (vendored Sentry xcframework, `scripts/fetch-sentry.sh`) |
| Debug tooling | `src/debug` source set | `#if DEBUG` in `MeTime/Debug` |

Design tokens live in `design/tokens.json`; `./gradlew generateTokens` writes both apps' token files
(both builds run it, and CI fails if they're stale). Illustrations are SVGs in
`design/illustrations/`, converted by `scripts/convert-illustrations.py`.

## How to

**Add a setting**: add its key and default to `SettingsRegistry`, a typed accessor to
`SettingsRepository`, then the row on both Settings screens. Only add it with the feature that
ships it (FR-017). Privacy settings need a disclosure and a `consentedAt`.

**Change the database schema**: edit the `.sq` files, add a numbered migration (`.sqm`), bump
`LibrarySchema.version`, and add the previous version's fixture database to
`shared/src/commonTest/resources/fixtures/` (`./gradlew :shared:generateFixtures`).
`MigrationFixturesTest` migrates every fixture and checks every row survives;
`verifySqlDelightMigration` checks the migrations match the schema. Since feature 006,
`playlist_entry` has foreign keys to `content_item` and `feed_episode`, so rebuild either table by
create-copy-drop-rename, never drop-and-recreate. Playlist positions may have gaps after a
duplicate merge: the rule is ordered and unique, not dense.

**Add a playlist field** (feature 006): add the column to `playlist` in `Playlist.sq` and a
migration as above. Add it to `Entities.Playlist`, and to `PlaylistSummary` if the list shows it.
Validate it in `PlaylistRules`, and add it to export (`PlaylistDto`, the schema,
`docs/export-format.md`). Keep names and other user text out of `toString` (Constitution X).

**Recognise a new source or link form** (feature 003): add the host and its rules to
`SourceRecognizer` (source, kind, identity key), any tracking parameters to `LinkNormalizer`, a
wrapper to `Wrappers` when the real link is readable from it, the share shape to `ShareFixtures`,
and tests in `SourceRecognizerTest`. If the source has a public oEmbed or embed address, add it as
step 2 in `LookupPlanner` and `contracts/details-lookup.md`, with a recorded response in
`shared/src/commonTest/resources/lookup/` and a `DetailsParserTest` case.

**Add "Open in <app>" for a source** (feature 004): give its `SourceProfile` an `ExternalApp` (name,
iOS probe scheme, Android package names, the web hosts it claims), register the profile in
`SourceProfiles.all`, add the scheme to `LSApplicationQueriesSchemes` in `iosApp/project.yml` and
the packages to `<queries>` in the Android manifest (`AppDeclarationsTest` on both platforms fails
until you do), and add rows to `SourceProfilesTest`, which pins how every source opens. No viewer
code changes.

**Play a source inside MeTime** (feature 004): give its profile a `viewerFor` that returns
`ViewerPlan.Embedded` with an `EmbedPage` (the page's HTML, built with `EmbedHtml` escaping;
`baseUrl` from the app ID; where links go; shape; any notice its terms require), make the page
speak contracts/embed-bridge.md, and override `fallbacks` if its order differs. Check the source's
own embedding terms first and write them down as research R11 does for YouTube (identification,
overlays, autoplay, cookies, storage, links); test with a fake page in each app's UI tests, never
the live service. Only a source that needs a native player needs a new `ViewerPlan` case and a
viewer on each app.

**Add a lookup step** (feature 003): plan it in `LookupPlanner` (address, accept header, byte cap),
parse it in `DetailsParser` (linear scans only, every value cleaned and validated), list it in
`contracts/details-lookup.md` and review invariant 21, and check both apps' fetchers still only
make the requests the contract lists (the no-network tests).

**Add something that sends data off the device** (Constitution III v2.1). Two kinds:

- *Collection* (crash reports, diagnostics, analytics, experiments): its own setting with a
  disclosure, off by default unless it's crash reports or technical diagnostics, through a
  platform bridge.
- *Needed for app functionality* (for example the Library loading an item's picture from its own
  address, or later its details): no setting, but only what the feature needs, only to where the
  content comes from, only when needed, with no cookies, referrer or identifiers, never notes or
  local file names, and listed in the privacy policy (review invariant 20 shows how pictures do it).

Either way, keep `NoNetworkTrafficTest` / `NoNetworkUITests` passing (nothing sent with every
setting off and no such feature in use; only diagnostics requested by default), and update
`docs/store-privacy.md` and the privacy manifest.

**Read a new feed field**: parse it in `FeedFormats` (RSS) or the Atom reader into `ParsedItem` /
`ParsedFeed`, with a size limit and `FeedText` for text; add it to `FeedParser.item`'s validation;
store it in `feed_episode` or `feed_show` (a schema change: see above) through `FeedMerge` and
`ShowsRepository`; cover it with a fixture in `shared/src/commonTest/resources/feeds/` and
`FeedParserTest`, and say in `contracts/feed-format.md` what's read.

**Support a new media type**: add its MIME type or extension to `FeedParser.mediaKind` (and
`MediaKind` if it's a new kind), make sure both players can play it, and add a case to
`FeedParserTest`; anything unknown stays `OTHER` and isn't offered for playing.

## Tests

| Where | What |
|-------|------|
| `shared/src/commonTest` | Core logic on JVM and the iOS simulator |
| `shared/src/jvmTest` | Export schema contract, export performance, migration fixtures |
| `androidApp/src/androidTest` | Compose UI, accessibility checks, adaptive layout, no-network, export/erase |
| `androidApp/src/test` | Roborazzi screenshots (baselines in `src/test/screenshots`) |
| `androidApp/benchmark` | Startup benchmark with the 10,000-item library |
| `iosApp/MeTimeTests` | Swift Testing, snapshot tests (`__Snapshots__`) |
| `iosApp/MeTimeUITests` | XCUITest: navigation, accessibility audits, iPad layout, settings, export/erase, launch time |
