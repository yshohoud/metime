# Tasks: Save from other apps, and delete items

**Input**: Design documents from `/specs/003-share-to-save/`

**Prerequisites**: [plan.md](./plan.md), [spec.md](./spec.md), [research.md](./research.md),
[data-model.md](./data-model.md), [contracts/capture-api.md](./contracts/capture-api.md),
[contracts/details-lookup.md](./contracts/details-lookup.md),
[contracts/share-entry.md](./contracts/share-entry.md), [quickstart.md](./quickstart.md)

**Tests**: Included. Constitution V requires tests first for core logic (share-payload parsing,
source detection, persistence and migrations) and an end-to-end test per platform for the share
entry points; the project owner asked for automated tests on every feature. Each test task is
written before its implementation and must be seen failing first.

**Organization**: by user story (spec.md), numbered in priority order. P1: US1 save while
online (primary case, MVP), US2 save while offline, US3 see it in the Library, US4 works from the
apps people share from. P2: US5 sharing something already saved, US6 delete an item.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: can run in parallel (different files, no dependency on unfinished tasks)
- **[Story]**: US1–US6 as in spec.md

## Path Conventions

- Shared core: `shared/src/commonMain/kotlin/app/metime/core/` (`core/` below), tests in
  `shared/src/commonTest/kotlin/app/metime/core/` (`coreTest/` below), JVM-only tests in
  `shared/src/jvmTest/…`
- SQL: `shared/src/commonMain/sqldelight/app/metime/db/`
- Android: `androidApp/src/main/kotlin/app/metime/android/` (`android/` below), debug-only code
  in `androidApp/src/debug/…`, tests in `androidApp/src/androidTest/…` and `androidApp/src/test/…`
- iOS app: `iosApp/MeTime/`; new Share Extension: `iosApp/MeTimeShare/`; tests in
  `iosApp/MeTimeTests/` and `iosApp/MeTimeUITests/`
- Data-model citations read `data-model.md <table or entity>.<field>`; the constraint lives there.

Before touching an area, check `CLEANUP.md` and fix matching open items in the same change
(T005 and T006 do this for the App Group items).

---

## Phase 1: Setup (Shared Infrastructure)

**Purpose**: dependencies, targets and fixtures the stories build on.

- [X] T001 Add `androidx.work:work-runtime-ktx` (current stable) and make `okhttp` a direct dependency of `androidApp` in `gradle/libs.versions.toml` and `androidApp/build.gradle.kts`; add `androidx.work:work-testing` to androidTest (plan.md Technical Context)
- [X] T002 Add the `MeTimeShare` app-extension target to `iosApp/project.yml`: Share Extension, embedded in MeTime, links `MeTimeCore`, App Group `group.com.shohoud.metime` in `iosApp/MeTimeShare/MeTimeShare.entitlements`, `MeTimeAppGroup` in its `Info.plist`, `NSExtensionActivationRule` per contracts/share-entry.md; add `BGTaskSchedulerPermittedIdentifiers` (`app.metime.details-lookup`) and the `fetch` background mode to the MeTime target; regenerate with `xcodegen` and confirm both targets build
- [X] T003 [P] Record lookup fixtures in `shared/src/commonTest/resources/lookup/`: one saved response per step-2 source in contracts/details-lookup.md (YouTube, TikTok, Spotify oEmbed JSON; Instagram, Facebook and Threads embed HTML; X syndication JSON), plus article, non-article, Open Graph-only, JSON-LD and non-UTF-8 web pages and hostile pages (script in title, bidi overrides, 3 MB body, relative and `http` picture addresses); strip anything personal; add a `README.md` with each fixture's origin and capture date (research.md R6) — Done; the 3 MB hostile body is generated in the test rather than committed. Live check: YouTube, TikTok, Spotify, X syndication and Instagram embed answer as planned; the Facebook plugin page gave only a generic image for the sample post and the Threads sample was text-only, so T101 confirms both with more posts.
- [X] T004 [P] Add a `ShareFixtures` catalogue in `shared/src/commonTest/kotlin/app/metime/core/capture/ShareFixtures.kt` with the share shapes each app in spec User Story 5 sends today (bare link, link + subject, text with link, short links, wrapped links), to be extended from the app matrix (T101)

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: schema v2, storage locations, shared types and cross-process safety every story
needs. ⚠️ No story work starts until this phase is done.

### Tests (write first, must fail)

- [X] T005 [P] Write `iosApp/MeTimeTests/AppGroupTests.swift`: a missing App Group container is a startup error shown to the user, not a silent fallback to the app container; debug and release builds use different App Group ids on device (fixes CLEANUP.md "Silent fallback when the App Group container is missing")
- [X] T006 [P] Write `iosApp/MeTimeTests/BackgroundSuspensionTests.swift`: library writes that may run while the app is backgrounded (inbox drain, lookups) are wrapped in `beginBackgroundTask`, (the connection-close part is left open in CLEANUP.md for a device check) (fixes CLEANUP.md "holding a WAL connection in the App Group container across suspension (0xdead10cc)")
- [X] T007 [P] Write `shared/src/jvmTest/…/library/MigrationFixturesTest.kt` coverage for v1 → v2: every row of `fixtures/library-v1.db` survives; data-model.md `content_item.identity_key` equals the old `url`; `content_item.deleted_at`, `shared_text`, `shared_from_app`, `shared_from_basis` are null; `content_item_url_unique` is gone and `content_item_identity_live` exists; `details_lookup` exists and is empty (invariants 2–3, research.md R9)
- [X] T008 [P] Extend `coreTest/library/ValidationTest.kt` for data-model.md `content_item.identity_key`, `content_item.shared_text`, `content_item.shared_from_app`, `content_item.shared_from_basis` (unknown values survive), `content_item.deleted_at` and `details_lookup.attempts`, `details_lookup.next_attempt_at`, `details_lookup.last_outcome` (invariant 4)
- [X] T009 [P] Write `coreTest/library/ConcurrentWriterTest.kt` (JVM): two connections to one WAL library with `busy_timeout` 2000 both commit short overlapping writes without `SQLITE_BUSY` (research.md R11)
- [X] T010 [P] Extend `coreTest/erase/EraseServiceTest.kt` and `coreTest/storage/StorageUsageServiceTest.kt`: files under `inbox/` and `pictures/` are counted by Storage and removed by Erase (data-model.md Files outside the database)

### Implementation

- [X] T011 Add the v1 → v2 migration `shared/src/commonMain/sqldelight/app/metime/db/1.sqm`: new columns data-model.md `content_item.deleted_at`, `content_item.identity_key` (filled from `url`), `content_item.shared_text`, `content_item.shared_from_app`, `content_item.shared_from_basis`; drop `content_item_url_unique`; create `content_item_identity_live` and `content_item_deleted_at`; create table `details_lookup` per data-model.md `details_lookup.item_id`, `details_lookup.purpose`, `details_lookup.attempts`, `details_lookup.next_attempt_at`, `details_lookup.last_outcome` (primary key `(item_id, purpose)`); update `ContentItem.sq` and add `DetailsLookup.sq` to match; run `./gradlew :shared:verifySqlDelightMigration`
- [X] T012 Generate `shared/src/commonTest/resources/fixtures/library-v2.db` with `./gradlew :shared:generateFixtures` (CLAUDE.md, T102 rule)
- [X] T013 Add the new field rules to `core/library/Validation.kt` (T008)
- [X] T014 [P] Add `inboxDir` and `picturesDir` to `AppStorageLocations` in `core/platform/PlatformServices.kt`; include both in Erase (`core/erase/`) and Storage (`core/storage/StorageUsageService.kt`) (T010)
- [X] T015 [P] Set `PRAGMA busy_timeout = 2000` in both database driver factories (`core/platform/DatabaseDriverFactory.kt` and the platform `actual`s) (T009)
- [X] T016 Add the domain types in `core/capture/CaptureModel.kt` and `core/lookup/LookupModel.kt` per data-model.md Domain types and contracts/capture-api.md (`SharePayload`, `SharedPreview`, `ParsedLink`, `Recognition`, `SharingApp`, `CaptureOutcome`, `ItemDetails`, `LookupRequest`, `LookupStep`, `FetchResponse`, `LookupResult`)
- [X] T017 [P] State the backup policy of `inbox/` and `pictures/` (both included) in Android `androidApp/src/main/res/xml/data_extraction_rules.xml` and `backup_rules.xml`, and confirm neither is marked excluded on iOS (invariant 19)
- [X] T018 [P] Make a missing App Group container a startup error and give debug builds their own App Group id in `iosApp/project.yml`, `iosApp/MeTime/Shell/AppModel.swift` and `shared/src/iosMain/…/IosPlatformServices.kt`; mark the CLEANUP.md item fixed (T005)
- [X] T019 [P] Wrap background-time library writes in `beginBackgroundTask` (`iosApp/MeTime/Shell/BackgroundWork.swift`, used from `AppModel.swift`); closing the connection on suspension is left open in CLEANUP.md until a device shows the idle connection alone triggers 0xdead10cc (T006)

**Checkpoint**: schema v2 migrates every fixture; both apps start with the new storage folders.

---

## Phase 3: User Story 1 - Save something from another app while online (Priority: P1) 🎯 MVP

**Goal**: the primary case. Online, sharing a link (or text containing one) to MeTime saves it,
confirms within a second in each platform's idiom, returns the user to the app they were in, and
within seconds keeps the item's title, picture and length with it, without MeTime being opened.

**Independent Test**: on each platform, online, share an article from a browser and a video from
YouTube without opening MeTime; each is confirmed in under a second with no further tap; 10
seconds later both are at the top of the Library with title and picture (spec User Story 1,
quickstart scenario 1).

### Tests (write first, must fail)

- [X] T020 [P] [US1] Write `coreTest/capture/ShareParserTest.kt`: first `http`/`https` link from the URL field else the text; validation per data-model.md `content_item.url` (no credentials, ≤ 2,048 characters, host present); `NoLink` and `UnsupportedLink` outcomes; the rest of the text becomes data-model.md `content_item.shared_text`; initial title order (subject → first title-like line → readable address) within feature 001's title limit (FR-003, FR-004, FR-009, research.md R3)
- [X] T021 [P] [US1] Write `coreTest/capture/LinkNormalizerTest.kt`: scheme and host lower-cased, fragment removed, every tracking parameter in research.md R3's table removed (one case each), other parameters kept in order (FR-011 groundwork)
- [X] T022 [P] [US1] Write `coreTest/capture/SourceRecognizerTest.kt`: every row of research.md R4's table, including short links (`youtu.be`, `vm.tiktok.com`, `fb.watch`, `spotify.link`), mobile and `music.` hosts, `/shorts/`, `/reel/`, `/intl-xx/`, Apple Podcasts `?i=`, RSS paths; the identity key per row for data-model.md `content_item.identity_key`; unknown hosts become `web`/`link` (FR-008, FR-027)
- [X] T023 [P] [US1] Write `coreTest/capture/CaptureInboxTest.kt`: an entry is written atomically (temp + rename) with the fields of data-model.md Inbox entry; an unreadable entry is moved to `quarantine/inbox/` and counted, never deleted; `drainInbox` applies entries oldest first (research.md R1)
- [X] T024 [P] [US1] Write `coreTest/capture/CaptureServiceTest.kt`: `capture` inserts an item (source and kind from `SourceRecognizer`, `enrichment_status = pending`), a `saved` engagement event whose id is the inbox entry id, and a data-model.md `details_lookup.next_attempt_at` = now row, in one transaction, then deletes the inbox file; applying the same entry twice changes nothing; with the library unavailable or past the deadline the outcome is `Queued` and the file stays; out-of-space and storage errors give `Failed` with nothing half-written; `capture` makes no network call (FR-005, FR-007, contracts/capture-api.md Guarantees)
- [X] T025 [P] [US1] Write `shared/src/jvmTest/…/capture/CaptureDurabilityTest.kt` for SC-003: 1,000 shares (mixed sources, online/offline) with failures injected between each step of capture and drain; every share reported `Saved`, `AlreadySaved` or `Queued` is in the library after a final drain, and no share creates two items
- [X] T026 [P] [US1] Write `coreTest/capture/CaptureCoreTest.kt`: `CaptureCore` saves into an up-to-date library without running integrity checks, repair or migration; with an older or newer schema version, or a library that fails to open, it returns `Queued` and leaves the entry in the inbox (research.md R11)
- [X] T027 [P] [US1] Write `coreTest/lookup/DetailsParserTest.kt` with the T003 fixtures: oEmbed JSON for YouTube, TikTok, Spotify; embed HTML for Instagram, Facebook, Threads; X syndication JSON; Open Graph, Twitter-card, `<title>`, JSON-LD `wordCount`/`duration`/`@type`; word count of `<article>` or `<p>` text; charset handling; article upgrade rule; hostile fixtures yield plain-text titles ≤ 500 characters with tags, control and bidi-override characters removed, https-only picture addresses ≤ 2,048 characters, durations 0–48 h and word counts 0–500,000, and nothing can change data-model.md `content_item.url` (FR-018, research.md R6)
- [X] T028 [P] [US1] Write `coreTest/lookup/LookupPlannerTest.kt`: the step order of research.md R6 per source; each request matches contracts/details-lookup.md (address, max bytes, accept); X's derived token matches recorded examples; `SystemLinkPreview` is planned only where the platform reports it has one; later steps fill only missing fields (FR-015, FR-017a)
- [X] T029 [P] [US1] Write `coreTest/lookup/DetailsLookupServiceTest.kt`: `complete` writes found details to the item at once (data-model.md `content_item.metadata` keys, `content_item.thumbnail_url`, `content_item.enrichment_status`), queues the picture download, and makes `LibraryFeed.changes` emit; a lookup for an item marked as deleted is discarded; the final address only feeds the identity key; a failed attempt is recorded in data-model.md `details_lookup.last_outcome` and left pending for the retry schedule (FR-015b)
- [X] T030 [P] [US1] Write `coreTest/lookup/KeptPicturesTest.kt`: a picture (from the sharing app's preview, an embed page, the system preview or a web address) is decoded with a pixel limit, resized to ≤ 1,280 px, re-encoded and stored as `pictures/<itemId>.jpg` with `metadata.picture_kept = true`; a kept picture is never replaced by a later step; an oversized or undecodable picture is skipped and retried through a data-model.md `details_lookup.purpose` = `keep_picture` row; an item from before this feature has its picture kept when the Library's loader hands over the bytes for its on-screen card, and no request is made for items not shown (FR-015a, FR-015b, Constitution III, data-model.md Files outside the database)
- [X] T031 [P] [US1] Write `coreTest/capture/SharedPreviewTest.kt`: a `SharedPreview` image in the payload is written next to the inbox entry, kept as the item's picture on apply within the 700 ms deadline or skipped if it doesn't fit; a preview title is used before the readable address (FR-015 step 1, research.md R6a)
- [X] T032 [P] [US1] Write `androidApp/src/androidTest/…/share/ShareActivityTest.kt`: `ACTION_SEND` intents (bare link, link + `EXTRA_SUBJECT`, text with link, no link, `ftp:` link) produce the right item or none and the message in contracts/share-entry.md; the activity finishes within 1 s; a share on first launch also completes first-launch setup; with MockWebServer serving the page, the item has its title and kept picture within 10 s without the Library being opened (FR-001–FR-010, SC-004, Constitution V end-to-end test)
- [X] T033 [P] [US1] Write `androidApp/src/androidTest/…/lookup/DetailsLookupWorkerTest.kt` with `WorkManagerTestInitHelper` and MockWebServer: the worker runs due lookups with the headers, redirect, timeout and size rules of contracts/details-lookup.md (no cookies, referrer or identifiers), keeps the picture, and re-enqueues itself for the next due time
- [X] T034 [P] [US1] Write `iosApp/MeTimeTests/ShareModelTests.swift`: the extension's model turns `public.url`, `public.plain-text` and attributed title inputs into a `SharePayload` and maps each `CaptureOutcome` to the message in contracts/share-entry.md, against a real `CaptureCore` in a temporary App Group folder
- [X] T035 [P] [US1] Write `iosApp/MeTimeTests/DetailsLookupRunnerTests.swift` against a local test server: the `URLSession` fetcher follows contracts/details-lookup.md; the background-session completion path hands the downloaded body to the core and deletes unread one over its max bytes or of the wrong type; links ending in media or document extensions are kept out of the background session; `LPMetadataProvider` results are passed as `SystemPreview`
- [X] T036 [P] [US1] Write `iosApp/MeTimeUITests/ShareFromSafariUITests.swift`: online, share a page served by the local test server from Safari to MeTime, see "Saved to MeTime", return to Safari without a tap, open MeTime and find the item with its title and picture (Constitution V end-to-end test)
- [X] T037 [P] [US1] Extend the no-network tests `androidApp/src/androidTest/…/NoNetworkTrafficTest.kt` and `iosApp/MeTimeUITests/NoNetworkUITests.swift`: with both privacy settings off, a share then a wait makes only the requests in contracts/details-lookup.md, to the share's own source; deleting and undoing an item makes no request at all (SC-007, FR-020, FR-033)

### Implementation

- [X] T038 [P] [US1] Implement `ShareParser` in `core/capture/ShareParser.kt` (T020)
- [X] T039 [P] [US1] Implement `LinkNormalizer` with the tracking-parameter table in `core/capture/LinkNormalizer.kt` (T021)
- [X] T040 [P] [US1] Implement `SourceRecognizer` with research.md R4's full table in `core/capture/SourceRecognizer.kt` (T022)
- [X] T041 [P] [US1] Implement `CaptureInbox` in `core/capture/CaptureInbox.kt`, entry format per data-model.md Inbox entry (T023)
- [X] T042 [US1] Implement `CaptureService` (`capture`, `drainInbox`, 700 ms deadline) and the insert queries in `ContentItem.sq` and `DetailsLookup.sq`, writing data-model.md `content_item.url`, `content_item.identity_key`, `content_item.shared_text`, `content_item.enrichment_status` and `details_lookup.*` in one transaction in `core/capture/CaptureService.kt` (T024, T025)
- [X] T043 [US1] Wire `capture` into `AppCore` and drain the inbox as a startup step after the library opens, in `core/AppCore.kt` (contracts/capture-api.md Erase and startup)
- [X] T044 [US1] Implement `CaptureCore` in `core/capture/CaptureCore.kt` (T026)
- [X] T045 [P] [US1] Implement `DetailsParser` (oEmbed JSON, embed HTML, X syndication JSON, tolerant head and text scanner, charset decoding, validation) in `core/lookup/DetailsParser.kt` (T027)
- [X] T046 [P] [US1] Implement `LookupPlanner` (steps, endpoints, X token) in `core/lookup/LookupPlanner.kt` (T028)
- [X] T047 [US1] Implement `DetailsLookupService` (`due`, `nextDueAt`, `complete`) and its queries in `DetailsLookup.sq`, `core/lookup/DetailsLookupService.kt`, writing found details to data-model.md `content_item.metadata` (`word_count`, `author`, `site_name`, `picture_step`), `content_item.thumbnail_url` and `content_item.enrichment_status`, and queueing a data-model.md `details_lookup.purpose` = `keep_picture` row; expose it as `AppCore.lookups` (T029)
- [X] T048 [US1] Implement kept pictures (decode with pixel limit, resize, re-encode, store under `picturesDir`, set data-model.md `content_item.metadata` `picture_kept`, run `keep_picture` lookups, and `keepShownPicture(itemId, bytes)` for pictures the Library loader fetched for on-screen cards of older items) in `core/lookup/KeptPictures.kt` through a new `PictureProcessor` platform adapter (each app resizes and re-encodes with its own image code); no bulk download after the upgrade (T030)
- [X] T049 [US1] Store `SharedPreview` with the inbox entry and keep it on apply in `core/capture/CaptureInbox.kt` and `core/capture/CaptureService.kt` (T031)
- [X] T050 [US1] Make the Library's picture loaders read a kept picture from `pictures/` before any request, and hand the bytes of a picture fetched for a card whose picture isn't kept yet to `keepShownPicture`: `android/library/Pictures.kt` (Coil) and `iosApp/MeTime/Library/Pictures.swift` (Nuke); map data-model.md `content_item.thumbnail_url` and `content_item.metadata` `picture_kept` to the card's picture in `core/feed/FeedItemMapper.kt`; a kept picture whose file is missing (after an Android cloud restore) falls back to `thumbnail_url` and is kept again
- [X] T051 [P] [US1] Implement `ShareActivity` (translucent, no animation, reads `EXTRA_TEXT`, `EXTRA_SUBJECT`, `EXTRA_TITLE`, starts the session if needed, shows a Toast for `Saved`/`Queued`/`AlreadySaved`, enqueues the lookup work, finishes) and its manifest entry with the `ACTION_SEND` `text/plain` filter in `android/share/ShareActivity.kt` and `androidApp/src/main/AndroidManifest.xml` (contracts/share-entry.md, research.md R2) (T032)
- [X] T052 [P] [US1] Implement the Android failure card (Material 3 bottom surface, no buttons or scrim, live-region announcement, closes after `getRecommendedTimeoutMillis(6000, FLAG_CONTENT_TEXT)`, tap outside closes) in `android/share/ShareFailureCard.kt` (FR-006a)
- [X] T053 [P] [US1] Read the sharing app's preview (`clipData` image under the share's grant, `EXTRA_TITLE`) into `SharePayload.preview` in `android/share/SharedPreviewReader.kt` (research.md R6a)
- [X] T054 [P] [US1] Implement `OkHttpDetailsFetcher` (no cookie jar, no cache, neutral user agent, `Accept-Language`, https-only redirects to public addresses, 10 s timeout, byte cap) in `android/lookup/OkHttpDetailsFetcher.kt` (T033)
- [X] T055 [US1] Implement `DetailsLookupWorker` and `LookupScheduler` (unique work `details-lookup`, `KEEP`, run due lookups, re-enqueue at `nextDueAt`, drain at app start) in `android/lookup/` (T033, research.md R7)
- [X] T056 [P] [US1] Implement the Share Extension: `ShareViewController` hosting SwiftUI, `ShareModel` reading the extension items into a `SharePayload` and calling `CaptureCore`, and `ConfirmationCard` (Liquid Glass, checkmark, VoiceOver announcement, 0.8 s for success, ≥ 6 s and tap-to-close for failures, fade under Reduce Motion) in `iosApp/MeTimeShare/` (contracts/share-entry.md, research.md R2) (T034)
- [X] T057 [P] [US1] Implement `URLSessionDetailsFetcher` (ephemeral configuration, no cookies or cache, same headers and limits) in `iosApp/MeTime/Lookup/URLSessionDetailsFetcher.swift` (T035)
- [X] T058 [P] [US1] Implement `SystemLinkPreview` (`LPMetadataProvider`, 10 s timeout, image encoded for the core) in `iosApp/MeTime/Lookup/SystemLinkPreview.swift` (research.md R6b)
- [X] T059 [US1] Implement `BackgroundLookups`: the background `URLSession` (App Group shared container) used by the extension for steps 2 and 4 and for kept-picture downloads (expected size declared, media and document links excluded, files size- and type-checked before parsing), the app-delegate adaptor in `iosApp/MeTime/Shell/AppDelegate.swift` handling `handleEventsForBackgroundURLSession`, `BGAppRefreshTask` registration and scheduling at `nextDueAt`, and the foreground `DetailsLookupRunner`, in `iosApp/MeTime/Lookup/` (T035, research.md R7)
- [X] T060 [US1] Start the step-2 or step-4 background request from the extension (`CaptureCore.backgroundLookupRequest`) and read the host app's preview (`loadPreviewImage`, `LPLinkMetadata`) into `SharePayload.preview` in `iosApp/MeTimeShare/ShareModel.swift` (research.md R6a, R7) (T036)
- [X] T061 [US1] Add the localised strings for every message in contracts/share-entry.md to `androidApp/src/main/res/values/strings.xml` and the iOS string catalogs of both targets, using proper plural and format APIs (FR-022)
- [X] T062 [P] [US1] Add Roborazzi screenshots of the failure card (light, dark, largest font, RTL) in `androidApp/src/test/…/share/ShareFailureCardScreenshotTest.kt` and iOS snapshot tests of `ConfirmationCard` in `iosApp/MeTimeTests/ConfirmationCardSnapshotTests.swift` (SC-008); done as two screens (`share-saved`, `share-problem`) in `iosApp/MeTimeTests/SnapshotTests.swift`, references recorded on CI
- [X] T063 [US1] Add review invariant 21 (details lookups: only contracts/details-lookup.md's requests, headers and limits; every picture kept as item data) to `docs/REVIEW_INVARIANTS.md`, and update invariants 7, 19 and 20 for the new requests, the `inbox/` and `pictures/` folders, and pictures being kept as item data (the cache only serves pictures not kept yet) (T037)

**Checkpoint**: online sharing works end to end on both platforms; this is the MVP.

---

## Phase 4: User Story 2 - Save while offline (Priority: P1)

**Goal**: with no connection the save works exactly the same; details fill in by themselves when
the connection returns, and failing sources are retried a limited number of times.

**Independent Test**: airplane mode on, share from a browser: confirmed in under a second, item
shown with a readable address and placeholder; airplane mode off: title and picture fill in; a
source that errors keeps the item and is retried (spec User Story 2, quickstart scenario 2).

### Tests (write first, must fail)

- [X] T064 [P] [US2] Write `coreTest/lookup/RetryScheduleTest.kt` for data-model.md `details_lookup.attempts`, `details_lookup.next_attempt_at`, `details_lookup.last_outcome`: retries at 5 min, 30 min, 2 h, 12 h, 24 h; 404/410 end as `failed` at once; nothing usable ends as `done`; the sixth failure sets data-model.md `content_item.enrichment_status` to `failed` and removes the row (FR-016)
- [X] T065 [P] [US2] Write `coreTest/lookup/OfflineLookupTest.kt`: `skippedOffline` doesn't use up an attempt; due lookups run when the connection returns; `capture` with a fetcher that fails every request still returns `Saved` within the deadline (FR-005, FR-017)
- [X] T066 [P] [US2] Write `androidApp/src/androidTest/…/share/OfflineShareTest.kt`: with the network off, `ShareActivity` saves and confirms; the lookup work waits on its network constraint (WorkManager test driver) and, once the constraint is met, the details and kept picture arrive from MockWebServer within 1 minute (SC-005)
- [X] T067 [P] [US2] Write `iosApp/MeTimeTests/OfflineLookupTests.swift`: with an unsatisfied path, due lookups call `skippedOffline` and make no request; when the path becomes satisfied with the app open, they run and the details arrive within 1 minute (SC-005); a `BGAppRefreshTask` is scheduled for the next due time

### Implementation

- [X] T068 [US2] Implement `RetrySchedule` and `skippedOffline` in `core/lookup/RetrySchedule.kt` and `core/lookup/DetailsLookupService.kt` (T064, T065)
- [X] T069 [P] [US2] Add `NetworkType.CONNECTED` to the lookup work and re-enqueue on failure with the schedule's delay in `android/lookup/LookupScheduler.kt` (T066)
- [X] T070 [P] [US2] Check `NWPathMonitor` before each lookup, call `skippedOffline` when offline, and run due lookups when the path becomes satisfied in `iosApp/MeTime/Lookup/DetailsLookupRunner.swift` and `BackgroundLookups.swift` (T067)

**Checkpoint**: online and offline sharing both work.

---

## Phase 5: User Story 3 - See the saved item in the Library (Priority: P1)

**Goal**: a saved item is at the top of the Library straight away, including when the Library is
already open and the save came from another process.

**Independent Test**: share a YouTube link, a podcast link and an article link, open MeTime: all
three are at the top, newest first, with a source icon, kind and title; repeat with the Library
open in split view (spec User Story 3).

### Tests (write first, must fail)

- [X] T071 [P] [US3] Extend `coreTest/feed/LibraryFeedTest.kt`: `changes` emits after a capture, an inbox drain, an applied lookup and `libraryChangedElsewhere()`; a just-saved item is first with its known title and the kind's placeholder (FR-013, FR-014)
- [X] T072 [P] [US3] Write `iosApp/MeTimeTests/LibraryChangedNotificationTests.swift`: a write by a second `CaptureCore` followed by the Darwin notification `app.metime.library-changed` makes the open Library's model show the item without a refresh (research.md R11)
- [X] T073 [P] [US3] Write `androidApp/src/androidTest/…/library/LibraryAfterShareTest.kt`: with the Library on screen (two-pane window), a share through `ShareActivity` puts the item at the top without the list jumping away from the visible items, and its card fills in when details arrive (US3 scenario 2)

### Implementation

- [X] T074 [US3] Add `libraryChangedElsewhere()` (drain inbox, then notify the feed's queries) to `core/AppCore.kt` and make `LibraryFeed.changes` re-emit on it in `core/feed/LibraryFeed.kt` (T071)
- [X] T075 [P] [US3] Post `app.metime.library-changed` from the extension after `capture` in `iosApp/MeTimeShare/ShareModel.swift`; observe it, and the scene becoming active, in `iosApp/MeTime/Shell/AppModel.swift` and call `libraryChangedElsewhere()` (T072)
- [X] T076a [US3] Tell the user when shares were set aside because they couldn't be applied (`core.capture.setAsideCount()`, invariant 6, batch 2 review H1): a notice in the Library on both platforms ("N shares couldn't be saved"), with the entries kept in `quarantine/inbox/` for export or support
- [X] T076 [US3] Confirm the Android Library keeps its place when an item is inserted at the top during a share (feature 002 `pagesThrough` behaviour) and fix `android/library/LibraryScreen.kt` if T073 fails

**Checkpoint**: the save-then-see loop works with the Library open or closed.

---

## Phase 6: User Story 4 - Works from the apps people actually share from (Priority: P1)

**Goal**: shares from YouTube, Facebook, Instagram, TikTok, X, Spotify and browsers are saved
with the right source and kind, wrappers are unwrapped, and the sharing app is identified.

**Independent Test**: online, share each app's content from the table in spec User Story 4 on
both platforms; each item has the expected source, kind, sharing app, title and picture
(quickstart scenario 7).

### Tests (write first, must fail)

- [X] T077 [P] [US4] Write `coreTest/capture/WrapperUnwrapTest.kt`: each wrapper in research.md R3 unwraps to its target on the device; `t.co` and unknown wrappers stay as shared; a wrapper whose target isn't http(s) is left wrapped (FR-026)
- [X] T078 [P] [US4] Write `coreTest/capture/SharingAppDetectorTest.kt`: reported Android packages map through the table to app keys, unmapped ones become `android:<package>`, MeTime's own package and the system chooser are ignored; with nothing reported, share-text traits and then the link's source give an inferred app; otherwise unknown; the result fills data-model.md `content_item.shared_from_app` and `content_item.shared_from_basis`, and reported always wins over inferred (FR-027a, SC-009a, research.md R8)
- [X] T079 [P] [US4] Write `coreTest/capture/ShareFixturesTest.kt`: every share shape in `ShareFixtures` (T004) is saved with its expected source, kind and identity key (SC-009)
- [X] T080 [P] [US4] Extend `androidApp/src/androidTest/…/share/ShareActivityTest.kt`: the activity passes `referrer` and `EXTRA_CALLING_PACKAGE` to the core as the reported app

### Implementation

- [X] T081 [P] [US4] Implement the outgoing-link wrappers in `core/capture/Wrappers.kt` and call them from `ShareParser` (T077)
- [X] T082 [P] [US4] Implement `SharingAppDetector` and its package table in `core/capture/SharingAppDetector.kt`, called from `CaptureService` with no I/O (FR-027b) (T078, T079)
- [X] T083 [P] [US4] Read `Activity.referrer` and `ShareCompat.IntentReader.callingPackage` into `SharePayload.reportedApp` in `android/share/ShareActivity.kt` (T080)
- [X] T084 [US4] Add a debug-only "Last capture" row (source, kind, sharing app and basis, picture step; no link or title) to the Android debug menu in `androidApp/src/debug/…` and the iOS debug menu under `#if DEBUG` in `iosApp/MeTime/Debug/` (quickstart scenario 7, invariant 15)

**Checkpoint**: all P1 stories done.

---

## Phase 7: User Story 5 - Sharing something already saved (Priority: P2)

**Goal**: a repeat share, in any form, never creates a second item; it moves the item to the top,
counts as another save and says "Item was already in MeTime".

**Independent Test**: save a YouTube video by its full address, share its `youtu.be` link: one
item, at the top, notice says it was already in MeTime (spec User Story 5).

### Tests (write first, must fail)

- [X] T085 [P] [US5] Extend `coreTest/capture/CaptureServiceTest.kt`: a live item with the same data-model.md `content_item.identity_key` gives `AlreadySaved`, bumps `saved_at`, appends new shared text within data-model.md `content_item.shared_text`'s limit without repeating text already there, records another `saved` event, and keeps progress, notes and details; an item marked as deleted (data-model.md `content_item.deleted_at`) never matches (FR-011, FR-012, FR-032)
- [X] T086 [P] [US5] Write `coreTest/lookup/DuplicateMergeTest.kt`: when a lookup resolves a short link to a key another live item has, the older item keeps its progress and notes and receives the newer one's events and shared text, `saved_at` becomes the later of the two, the newer row is removed, and nothing is lost; without a match nothing merges (research.md R5, SC-003)
- [X] T087 [P] [US5] Write `coreTest/capture/IdentityBackfillTest.kt`: after the upgrade, existing items get recognised keys in batches; two existing items that would collide keep their plain keys and are counted, never merged (research.md R9)

### Implementation

- [X] T088 [US5] Implement duplicate detection and bump in `core/capture/CaptureService.kt` with the queries in `ContentItem.sq` (T085)
- [X] T089 [US5] Implement the merge after short-link resolution in `core/lookup/DuplicateMerge.kt`, called from `DetailsLookupService.complete` (T086)
- [X] T090 [US5] Implement `IdentityBackfill` as a startup step in `core/capture/IdentityBackfill.kt` (T087)

**Checkpoint**: no duplicates from any form of the same link.

---

## Phase 8: User Story 6 - Delete an item (Priority: P2)

**Goal**: the user deletes an item from the Library; it disappears at once with Undo, stays
complete and counted for Insights, and its link can be saved again as a new item.

**Independent Test**: delete an item, undo (it's back exactly), delete again and restart (gone
from the Library and the export's items, history kept) (spec User Story 6).

### Tests (write first, must fail)

- [X] T091 [P] [US6] Write `coreTest/feed/LibraryItemsDeleteTest.kt`: `delete` sets data-model.md `content_item.deleted_at`, cancels the item's `details_lookup` row and keeps notes, playlist entries, history, details and kept picture; `undoDelete` clears it, the item is back in the same feed position, and a lookup that was pending is queued again, due now (data-model.md `details_lookup.next_attempt_at`); both make `changes` emit; unknown ids give `NotFound`; a failed write gives `Failed` and changes nothing (FR-028–FR-031)
- [X] T092 [P] [US6] Extend `coreTest/feed/LibraryFeedTest.kt`: items marked as deleted are absent from every page, `feedCount` and `pagesThrough`; deleting the last item gives an empty first page (FR-032, edge case "Deleting the last item")
- [X] T093 [P] [US6] Extend `shared/src/jvmTest/…/export/ExportSchemaContractTest.kt`: items marked as deleted are left out of `items`; live items carry `sharedText`, `sharedFromApp`, `sharedFromBasis`; `deletedItemHistory` lists each deleted item's id, kind, source, length, `deletedAt` and events with no title, link, picture, shared text or notes (FR-036, data-model.md Export)
- [X] T094 [P] [US6] Write `shared/src/jvmTest/…/feed/DeleteUndoStressTest.kt` for SC-011: 500 deletes with random undos and core restarts mid-offer; every undone item is unchanged, every deleted item stays marked, and engagement-event totals by kind and source are identical before and after
- [X] T095 [P] [US6] Write `androidApp/src/androidTest/…/library/DeleteItemTest.kt`: long press → Delete removes the card at once and shows a Snackbar with Undo; Undo restores it in place; TalkBack custom action "Delete" works; two deletes in a row undo independently; the accessibility checks pass on the menu and Snackbar, with Roborazzi screenshots in light, dark, largest font and RTL (SC-008, SC-010). Done as `DeleteItemTest` and `DeleteUiScreenshotTest`; the menu is captured as its item on a menu surface (Robolectric can't place the popup window), and the accessibility check is the TalkBack action test
- [X] T096 [P] [US6] Write `iosApp/MeTimeUITests/DeleteItemUITests.swift`: context menu → Delete removes the card and shows the Undo capsule; Undo restores it; the VoiceOver action works; shake-to-undo works; `performAccessibilityAudit()` passes with the capsule shown, plus snapshot tests in light, dark, largest text and RTL (SC-008, SC-010). Done as `DeleteItemUITests` and the `undo-capsule` snapshot screen (references recorded on CI); XCUITest can't trigger a custom accessibility action or a shake, so VoiceOver's Delete and shake-to-undo are checked by hand. Platform difference (invariant 14): iOS shows Undo for the latest delete only (a new delete replaces the capsule, and an earlier one can still be undone by shaking until the newest offer ends), while Android queues one Snackbar per delete

### Implementation

- [X] T097 [US6] Add `delete`/`undoDelete` (undo re-queues a pending lookup, FR-029) and their queries to `core/feed/LibraryItems.kt` and `ContentItem.sq`; add `deleted_at IS NULL` to every feed and count query (T091, T092)
- [X] T098 [US6] Update the export: skip deleted items, add the shared fields and `deletedItemHistory` in `core/export/` and `docs/export-format.md` (T093)
- [X] T099 [P] [US6] Add the Delete menu (long press, Material 3 dropdown), TalkBack custom action and Undo Snackbar (accessibility-recommended timeout for 10 s, one per delete) to `android/library/LibraryCard.kt` and `android/library/LibraryScreen.kt` (T095, research.md R10)
- [X] T100 [P] [US6] Add the context-menu Delete, `accessibilityAction(named:)`, `UndoCapsule` (6 s, extended while VoiceOver runs) and `UndoManager` registration to `iosApp/MeTime/Library/LibraryCard.swift`, `LibraryView.swift` and `UndoCapsule.swift` (T096, research.md R10)

**Checkpoint**: all six stories done.

---

## Phase 9: Polish & Cross-Cutting Concerns

- [ ] T101 Run the app matrix (quickstart scenario 7) on real Android and iOS devices with current store versions; fill the table into `specs/003-share-to-save/app-matrix.md`; add every new share shape to `ShareFixtures` (T004) and every new response to the lookup fixtures (T003); drop any step-2 embed address that no longer works from `LookupPlanner` and contracts/details-lookup.md; record SC-004 and SC-009a rates and raise any miss (plan.md Open Decisions)
- [X] T102 [P] Update `docs/store-privacy.md`, the privacy policy text, the iOS privacy manifests of both targets (`PrivacyInfo.xcprivacy`) and the Play data-safety notes for the details lookups and the system link preview (FR-020)
- [X] T103 [P] Update `docs/architecture.md`: share flow, inbox, `CaptureCore`, lookups and kept pictures, and the how-to for adding a recognised source or a lookup step
- [X] T104 [P] Add `capture`, `lookup` and delete coverage to `specs/001-app-core-settings/contracts/shared-core-api.md` (or link contracts/capture-api.md from it)
- [X] T105 Check every new log line against FR-021 and invariant 9 (no link, title or shared text) in `core/capture/`, `core/lookup/`, `android/share/`, `android/lookup/`, `iosApp/MeTimeShare/` and `iosApp/MeTime/Lookup/`
- [ ] T106 Measure SC-001 (share confirmed within 1 s in 95% of saves) and SC-004 (title and picture within 10 s online) on the reference devices with a 10,000-item library, cold and warm, and record the numbers in `specs/003-share-to-save/app-matrix.md`
- [ ] T107 Walk through quickstart.md scenarios 1–10 on a phone and a tablet per platform, including the upgrade from the previous build (scenario 10)
- [X] T108 Review the whole change with the code-reviewer agent with a data-loss focus on the share flow, inbox, migration, merge and delete (Constitution merge gates); fix every medium or higher finding; record out-of-scope findings in `CLEANUP.md`

---

## Dependencies & Execution Order

- **Setup (T001–T004)** → **Foundational (T005–T019)** → stories.
- **US1 (T020–T063)** first: the online save, with capture and details lookup, is what every other
  story builds on.
- **US2 (T064–T070)** needs US1 (it adds retries and offline handling to the same pipeline).
- **US3 (T071–T076)** needs US1.
- **US4 (T077–T084)** needs US1 (recognition is already in US1; US4 adds wrappers, sharing-app
  detection and the app checks).
- **US5 (T085–T090)** needs US1; the merge (T086, T089) uses US1's lookup.
- **US6 (T091–T100)** needs only Foundational (schema, feed filter) and can run in parallel with
  US1–US5.
- **Polish (T101–T108)** after the stories it covers; T101 can start once US1 and US4 are in a
  build.

Within each story: tests first and failing → core → apps → story checkpoint.

## Parallel Examples

- **Foundational**: T005–T010 together; then T014, T015, T017, T018, T019 alongside T011–T013.
- **US1**: T020–T037 together; then T038–T041 together and T045–T046 together; then T051–T054
  (Android) and T056–T058 (iOS) together once T042–T049 land.
- **US2**: T064–T067 together; then T069 and T070 together after T068.
- **US4**: T077–T080 together; then T081, T082, T083 together.
- **US6**: T091–T096 together; then T099 and T100 together after T097.

## Implementation Strategy

1. **MVP**: Setup, Foundational, US1. Online sharing works on both platforms, and items arrive in
   the Library with title and picture.
2. **Required completeness**: US2 (offline), US3 (live Library updates) and US4 (every listed app):
   all P1. Release-candidate quality for capture.
3. **P2**: US5 (duplicates) and US6 (delete; can be built in parallel by a second person from
   the start).
4. **Polish**: app matrix, privacy docs, performance, review.
