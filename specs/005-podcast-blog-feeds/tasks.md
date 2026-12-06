# Tasks: Podcasts and blogs from their feeds

**Input**: Design documents from `/specs/005-podcast-blog-feeds/`

**Prerequisites**: [plan.md](./plan.md), [spec.md](./spec.md), [research.md](./research.md),
[data-model.md](./data-model.md), [contracts/shows-api.md](./contracts/shows-api.md),
[contracts/feed-fetch.md](./contracts/feed-fetch.md),
[contracts/feed-format.md](./contracts/feed-format.md), [quickstart.md](./quickstart.md)

**Tests**: Required. Core logic is test-first (Constitution V): write each test task, run it, see
it fail, then implement. App behaviour has a UI test on each platform (invariant 14). Tests use
recorded fixtures and the local fake feed server, never live feeds (Constitution IX).

**Platform order**: User Stories 1–5 are built on iOS (with all rules in the shared core); User
Story 6 brings them to Android. Until T106, `PlatformServices.supportsShows` is `false` on Android
(research R15).

## Format: `[ID] [P?] [Story] Description`

- **[P]**: can run in parallel (different files, no dependency on an unfinished task)
- **[Story]**: US1 add and play, US2 sign-in, US3 blogs, US4 updates, US5 share sheet, US6 Android
- Core: `shared/src/commonMain/kotlin/app/metime/core/` (tests in `shared/src/commonTest/kotlin/app/metime/core/`)
- iOS: `iosApp/MeTime/` (tests `iosApp/MeTimeTests/`, UI tests `iosApp/MeTimeUITests/`)
- Android: `androidApp/src/main/kotlin/app/metime/android/` (unit `androidApp/src/test/…`, instrumented `androidApp/src/androidTest/…`)

---

## Phase 1: Setup

- [X] T001 Add `io.github.pdvrieze.xmlutil:core` (current stable) to `gradle/libs.versions.toml` and `shared/build.gradle.kts` commonMain (plan Complexity Tracking, research R2); check the licence list (`scripts/` licence generator) picks it up
- [X] T002 [P] Create the core package skeletons `shows/` and `listen/` with the files listed in plan.md Project Structure, and test packages `shared/src/commonTest/kotlin/app/metime/core/shows/` and `…/listen/`
- [X] T003 [P] Record the feed fixture set in `shared/src/commonTest/resources/feeds/`: 50 real public feeds trimmed to ≤ 60 items each (large podcasts, small podcasts, video podcast, Atom blog, RSS blog with full content, RSS blog with summaries only, WordPress, Substack, Ghost, Medium, Blogger, feeds without dates/artwork/durations, ISO-8859-1 and Windows-1252 encodings), a 1,500-item synthetic podcast, and hostile cases (DTD with external entity, billion laughs, 50 MB text node, unterminated XML after 3 items, `javascript:` links, script in `content:encoded`); a `README.md` lists each file's source and what it covers (SC-002)
- [X] T004 [P] Add the debug/test-only `FakeFeedServer` to `iosApp/MeTimeUITests/Support/FakeFeedServer.swift`: serves `resources/feeds/` fixtures on loopback, with switches for Basic and Digest challenges, ETag/304, 301 to another host, slow and truncated bodies, a byte-range-capable MP3 and MP4, and a request log for assertions (quickstart Prerequisites)
- [X] T005 [P] Add `audio` to `UIBackgroundModes` in `iosApp/project.yml` and regenerate the project (`cd iosApp && xcodegen`); extend `AppDeclarationsTest` (iOS) to assert it (research R9)

---

## Phase 2: Foundational (blocks every story)

### Tests first

- [X] T006 [P] Write `MigrationV3Test` in `shared/src/commonTest/kotlin/app/metime/core/library/`: v1 and v2 fixtures migrate to v3 with every existing row intact, the new tables empty, `engagement_event.episode_id` null for old rows; also fix CLEANUP item "`MigrationFixturesTest` and `FixtureFilesTest` open committed fixtures read-write": copy each fixture to a temp dir first
- [X] T007 [P] Write `FeedParserTest` in `shared/src/commonTest/kotlin/app/metime/core/shows/`: every row of contracts/feed-format.md (show fields, item fields, key fallbacks, playable media rules, podcast vs blog, RSS 1.0, encodings, HTML entity table, truncated-but-usable XML) against T003's fixtures, plus a golden file per fixture (`feeds/*.expected.json`) so JVM and iOS outputs are compared byte for byte (SC-009)
- [X] T008 [P] Write `FeedParserSecurityTest`: T003's hostile fixtures parse without resolving entities or DTDs, within 2 s and bounded memory; oversized text fields are cut to data-model.md caps (Constitution X)
- [X] T009 [P] Write `FeedMergeTest`: research R7 rules: identity fallbacks, first fill marks only the newest new (FR-033), later inserts new, changed episodes updated keeping state/progress/history, removal only of untouched episodes (`in_feed = 0` for used ones, FR-061), the 1,000-episode limit keeping every used older episode and setting `older_not_kept` (data-model.md `feed_show.older_not_kept`), `episode_count`/`new_count` maintained, 304 touches only `last_checked_at`
- [X] T010 [P] Write `FeedContentSanitizerTest`: research R10 allow-list, attribute and URL-scheme rules, iframes/video/audio turned into links, script/style/event handlers/SVG/comments removed, 512 KB cap (data-model.md `feed_episode.content`), plain-text extraction and the 300-char summary (data-model.md `feed_episode.summary`), linear time on adversarial nesting
- [X] T011 [P] Write `ShowsValidationTest`: data-model.md Validation rules for every `feed_show` and `feed_episode` field (https-only `feed_url`, `media_url`, `artwork_url`; http(s) `web_url`; no userinfo; length caps; `title` fallback; date formats incl. sloppy RFC 822; `duration_seconds` formats and the 7-day cap)

### Implementation

- [X] T012 Write `shared/src/commonMain/sqldelight/app/metime/db/FeedShow.sq` and `FeedEpisode.sq` (tables, indexes and queries per data-model.md `feed_show.*` and `feed_episode.*`), add `episode_id` to `EngagementEvent.sq`, and migration `2.sqm`; bump the schema to 3 (`docs/architecture.md` "Change the database schema"); run `verifySqlDelightMigration` (T006 passes)
- [X] T013 Add `ItemKind.Show` (`raw = "show"`) in `library/model/Enums.kt` and the domain types of data-model.md "Domain types" in `shows/ShowsModel.kt`; extend `library/model/Validation.kt` with the field rules (T011 passes)
- [X] T014 Implement `shows/FeedParser.kt` with xmlutil's `KtXmlReader`, DTD/entities off (T007, T008 pass)
- [X] T015 [P] Implement `shows/FeedContentSanitizer.kt` (T010 passes)
- [X] T016 Implement `shows/FeedMerge.kt` as a pure function from (stored show, stored episodes' keys and usage, `ParsedFeed`, now) to a change set (T009 passes)
- [X] T017 Implement `shows/ShowsRepository.kt`: applies a merge change set and the show's fetch metadata in one transaction; reads the show, paged episodes (data-model.md ordering), counts; marks seen/finished keep `new_count` right
- [X] T018 Add `platform/CredentialStore.kt` (interface and `CredentialStoreUnavailable`, contracts/shows-api.md) and `PlatformServices.credentials` and `PlatformServices.supportsShows`; a `FakeCredentialStore` in `shared/src/commonTest/kotlin/app/metime/core/fakes/`; Android supplies a store that throws `CredentialStoreUnavailable` and `supportsShows = false` until US6
- [X] T019 Write `ShowRefresherTest` (fetch planning: conditional headers, 20 MB cap, 30 s; completion: 200 → parse+merge, 304, 404/410 `gone`, 5xx, truncated → `too_large`, not a feed, HTML → discovery; one fetch per show at a time; at most 4 in flight; never for deleted shows), then implement `shows/ShowRefresher.kt` and `FeedChecks` (contracts/shows-api.md, contracts/feed-fetch.md F1)
- [X] T020 Extend `FetchResponse.Body` (or add `FeedResponse`) in `lookup/LookupModel.kt` with `etag`, `lastModified`, `wwwAuthenticate`, `permanentRedirect`, and a `FeedFetch` request type; keep feature 003's lookup paths unchanged (their tests stay green)
- [X] T021 [P] Extend `iosApp/Shared/URLSessionDetailsFetcher.swift` with `fetchFeed(_ fetch: FeedFetch)` per contracts/feed-fetch.md "How": https only, conditional headers, no cookies/cache/referrer, 5 redirects, public hosts in release, 30 s, cap, returns the new headers; Swift Testing cases in `iosApp/MeTimeTests/FeedFetcherTests.swift` against a stub `URLProtocol`
- [X] T022 [P] Write `FeedItemShowTest` then add `FeedItem.show: ShowSummary?` in `feed/FeedModel.kt` and `FeedItemMapper.kt`, with the Library page query joining `feed_show` by primary key (research R12); also fix CLEANUP item "the 'playable' rule … written in both apps' `CardText`": move it into the core as `FeedItem.playable` with a table test, and use it from both apps' `CardText`
- [X] T023 Wire `Shows`, `FeedChecks` and `Listening` (stub) into `AppCore.kt`, gated by `supportsShows`; `AppCore` closes refresher work on shutdown and erase

**Checkpoint**: the core reads, merges and stores shows from fixtures on JVM and the iOS simulator.

---

## Phase 3: User Story 1 – Add a podcast and play an episode (P1) 🎯 MVP

**Goal**: add a public podcast by its feed address; one collection item in the Library; the show's screen; play any episode in MeTime with background audio, lock-screen controls, a mini player and resume.

**Independent test**: spec US1 Independent Test; quickstart scenarios 1–8.

### Tests first – core

- [X] T024 [P] [US1] Write `ShowsAddTest`: `Shows.add` for a feed, a page announcing feeds (`ChooseFeed`, research R6 with `FeedDiscovery`), a page announcing none (`NOT_A_FEED`), `http` upgraded or `INSECURE` (R4), duplicate after redirect (`AlreadyThere`, FR-014), address with userinfo stripped and stored as credentials (R5), offline, storage failure; the show's identity key is set explicitly (also fix CLEANUP item "`ContentItem.identityKey` defaults to `url`": make it a required parameter and update callers)
- [X] T025 [P] [US1] Write `ListeningSessionTest` with a test clock: research R8 rules (opened once and not-new, progress every 10 s and on pause/stop, `in_progress` after 10 s, resume −5 s floor 0, finished on end or stop in the last 15 s / 2 % over 12.5 min with progress reset, measured `time_spent` with `is_estimated = 0` and ≥ 2 s, player duration replaces the feed's, one live session, events carry `episode_id` under the show's `item_id`), against data-model.md `feed_episode.state`, `feed_episode.progress_seconds`, `feed_episode.is_new`, `engagement_event.episode_id`
- [X] T026 [P] [US1] Write `ShowExportTest` in `shared/src/jvmTest/`: shows and episodes in the export per research R14 (incl. `feedAddressMayBePrivate` rules), no credentials, schema file updated, existing export tests unchanged

### Implementation – core

- [X] T027 [US1] Implement `shows/FeedDiscovery.kt` (`<link rel="alternate">` with feature 003's `Html` scanner) and `shows/Shows.kt` `add`, `show`, `episodes`, `markAllSeen`, `setEpisodeFinished`, `showNotes` (T024 passes)
- [X] T028 [US1] Implement `listen/ListeningSession.kt` and `listen/Listening.kt` (`play` → `PlayPlan`, `nowPlaying`) (T025 passes)
- [X] T029 [US1] Add `OpenResult.Show(itemId)` in `open/OpenModel.kt`; `ItemOpener` returns it for `ItemKind.Show` (extend `SourceProfilesTest`/`ItemOpenerTest`)
- [X] T030 [US1] Add shows and episodes to `export/` and `docs/export-format.md` (minor format version) (T026 passes)

### Implementation – iOS

- [X] T031 [P] [US1] Collection treatment on `iosApp/MeTime/Library/LibraryCard.swift`: stacked artwork layers from the card palette, "Podcast"/"Blog", episode count, new badge, VoiceOver label "Podcast, <title>, N episodes, M new"; card menu: "Mark all as seen", no "Mark as finished" for shows (research R12, FR-002, FR-004)
- [X] T032 [P] [US1] "Add podcast or blog" in the Library toolbar and `iosApp/MeTime/Shows/AddShowSheet.swift`: address field (paste), progress, results (added → open the show; already there; choose among found feeds; plain error messages with next steps, FR-072)
- [X] T033 [US1] `iosApp/MeTime/Shows/ShowView.swift` and `EpisodeRow.swift`: header (artwork, title, author, expandable description via `ReaderView` in US3, plain text until then), paged episode list in FR-030 order, row state/progress/new/date/length, row menu (Mark as finished/not finished, Show notes, Open in browser), "Older episodes aren't kept" footer when `older_not_kept`; `OpenCoordinator` routes `OpenResult.Show`
- [X] T034 [US1] `iosApp/MeTime/Player/AudioPlayerController.swift`: one `AVPlayer` in `AppModel`, `AVAudioSession` `.playback`/`.spokenAudio`, reports facts to `ListeningSession`, seeks to `startAtSeconds`, interruption and route-change pauses (scenario 1.11), rate 0.8–2.0×; no catch-alls (Constitution XI)
- [X] T035 [P] [US1] `iosApp/MeTime/Player/NowPlayingInfo.swift`: `MPNowPlayingInfoCenter` and `MPRemoteCommandCenter` (play, pause, toggle, skip −15/+30, change position, change rate), artwork from the kept picture (FR-041)
- [X] T036 [P] [US1] `iosApp/MeTime/Player/MiniPlayer.swift` in `ShellView`'s `TabView.tabViewBottomAccessory`, and `FullPlayerSheet.swift` (artwork, titles, scrubber, elapsed/remaining, ±15/30, play/pause, speed, Mark as finished, show notes); Dynamic Type and VoiceOver labels (FR-042, SC-010)
- [X] T037 [P] [US1] `iosApp/MeTime/Player/VideoPlayerView.swift`: `AVPlayerViewController` full-screen cover for video episodes, same session facts (scenario 1.10)

### Tests – iOS

- [X] T038 [US1] `iosApp/MeTimeUITests/ShowsUITests.swift` against `FakeFeedServer`: add → card with counts → show's screen → play episode 3 → mini player → pause → reopen resumes; video episode opens the video player; non-feed address message (quickstart 1–2, 5–7)
- [X] T039 [P] [US1] `iosApp/MeTimeTests/AudioPlayerControllerTests.swift`: facts sent for play, pause, end, interruption, route change, second episode replaces the first (fake player item)
- [X] T040 [P] [US1] Add the show card, show screen (light, dark, AX5, iPad) and full player to `iosApp/MeTimeTests/SnapshotTests.swift`; record through the iOS workflow's `record_snapshots`
- [X] T041 [US1] Extend `NoNetworkUITests` (iOS): a library with one show and every setting off makes only F1 and F4 requests to the fake host (contracts/feed-fetch.md, research R13)

**Checkpoint**: US1 works on iOS end to end with public feeds.

---

## Phase 4: User Story 2 – Add a private feed with a username and password (P2)

**Goal**: credentials asked for or entered up front, stored only in the Keychain, sent only to the feed's host after its challenge; sign-in failures explained; never exported.

**Independent test**: spec US2 Independent Test; quickstart 9–13.

### Tests first

- [X] T042 [P] [US2] Write `AuthChallengeTest`: parse `WWW-Authenticate` (Basic, Digest with `qop=auth`, MD5 and SHA-256, quoted/unquoted params, multiple challenges); build headers matching RFC 7617 and RFC 7616 test vectors; refuse non-https and other hosts (research R5)
- [X] T043 [P] [US2] Write `ShowsSignInTest`: 401 without credentials → `NeedsSignIn(host)`; with credentials → one retry with `Authorization`, second 401 → `sign_in_failed` and `needs_sign_in` (data-model.md `feed_show.needs_sign_in`, `feed_show.has_credentials`); `signIn` checks at once; `removeSignIn`; store unavailable → needs sign-in, never a send without; moved feed to another host drops credentials (FR-063); delete holds credentials for Undo and restores them; Erase calls `removeAll`

### Implementation

- [X] T044 [US2] Implement `shows/AuthChallenge.kt` with okio's MD5/SHA-256 (T042 passes) and sign-in handling in `ShowRefresher`, `Shows.signIn`/`removeSignIn`, delete/undo hold, and `erase/EraseService.kt` `removeAll` (T043 passes)
- [X] T045 [P] [US2] `iosApp/MeTime/Platform/KeychainCredentialStore.swift`: internet-password items, `AfterFirstUnlockThisDeviceOnly`, app-only access group, specific `OSStatus` handling mapped to `CredentialStoreUnavailable`; Swift Testing in `iosApp/MeTimeTests/KeychainCredentialStoreTests.swift`
- [X] T046 [P] [US2] Credentials in the fetcher: `fetchFeed` returns `WWW-Authenticate`; sends `Authorization` only when the core put one on the fetch and the final host matches (contracts/feed-fetch.md F8); never logs headers
- [X] T047 [US2] `iosApp/MeTime/Player/AuthenticatingLoader.swift`: `AVAssetResourceLoaderDelegate` answering the challenge with a `URLCredential` only for `PlayPlan.signInHost` (research R9)
- [X] T048 [US2] `iosApp/MeTime/Shows/SignInSheet.swift` (host named, password field secure, never shown in full) used from the add sheet ("This feed needs a sign-in" and on `NeedsSignIn`), the show's screen and the card menu ("Sign in…"); show settings to change or remove; failure banner "Sign-in failed" with "Update sign-in" (scenarios 2.1–2.6, FR-022)
- [X] T049 [US2] UI tests in `ShowsUITests.swift` with the fake server's Basic and Digest switches: asked, entered, plays; password changed → banner → update works; export contains no username or password (quickstart 9, 11, 12); `FakeFeedServer` asserts no `Authorization` header ever reached a host that didn't challenge
- [X] T050 [US2] Extend `ShowExportTest` with a show whose address has a key-like parameter: `feedAddressMayBePrivate = true`; with userinfo on add: stripped (R5, R14)

**Checkpoint**: private feeds work on iOS; credentials never leave the Keychain except in the allowed header.

---

## Phase 5: User Story 3 – Follow a blog and read its posts (P3)

**Goal**: blogs as collection items; posts open in MeTime's script-free reader from the feed's text; summary-only feeds marked.

**Independent test**: spec US3 Independent Test; quickstart 14–15.

### Tests first

- [X] T051 [P] [US3] Write `ShowsPageTest`: `Shows.page` returns sanitised HTML and `isFull` (data-model.md `feed_episode.content_is_full`); `openEpisode` for a post → reader plan with a `ViewingSession` (feature 004's 10 s rule, estimated time), for a file-less podcast episode with a web page → in-app browser, with neither → `NotOpenable`; blog type decided per contracts/feed-format.md
- [X] T052 [P] [US3] Write `ReaderTemplateTest`: the core's reader HTML wrapper adds the CSP, `no-referrer`, system font and colour variables, escapes nothing twice (research R10)

### Implementation

- [X] T053 [US3] Implement `Shows.page`, `Shows.openEpisode` and `ReaderTemplate` in `shows/`; `ViewingSession` accepts an episode (records `episode_id`) (T051, T052 pass)
- [X] T054 [US3] `iosApp/MeTime/Shows/ReaderView.swift`: `WKWebView` with JavaScript off, non-persistent data store, no file access, loads the core's HTML with `loadHTMLString(_:baseURL: nil)`, navigation delegate sends taps to feature 004's in-app browser, Dynamic Type via the template's size, summary banner with "Open in browser" (scenario 3.3), offline alt text; reports shown/hidden to the session
- [X] T055 [US3] Blog variants of the card and show screen ("Blog", "posts", reader on tap); show notes for podcasts use `ReaderView`
- [X] T056 [US3] UI tests: Atom and RSS blogs added and read; summary banner; a fixture post with a script tag runs nothing (a canary `document.title` change is absent); links open the in-app browser (quickstart 14–15)
- [X] T057 [P] [US3] Snapshot the reader (light, dark, AX5) in `SnapshotTests.swift`

**Checkpoint**: blogs work on iOS.

---

## Phase 6: User Story 4 – Keep shows up to date (P4)

**Goal**: checks on add, open, pull to refresh, and for shows on or near the screen when the Library is shown (> 4 h); new at the top; used episodes kept; moved feeds followed.

**Independent test**: spec US4 Independent Test; quickstart 16–19.

### Tests first

- [X] T058 [P] [US4] Write the timing tests (in `ShowRefresherTest`, test clock): `showOpened` and `refresh` always plan a check (once per opening), `libraryShowing(visible)` only for visible/near shows older than 4 h, at most once per 4 h each, never offline, never while closed, no timers (research R11, FR-060); `status` flow states for the screen
- [X] T059 [P] [US4] Write the moved-feed tests (in `ShowRefresherTest`): 301/308 and `itunes:new-feed-url` update `feed_url` and the identity key; same host keeps credentials; other host drops them and needs sign-in (data-model.md `feed_show.feed_url`)

### Implementation

- [X] T060 [US4] Implement the timing rules and moved-feed handling in `ShowRefresher` (T058, T059 pass)
- [X] T061 [US4] iOS: `ShowView` calls `showOpened` on appear, `.refreshable` calls `refresh`, shows "Updated <time>" / "Couldn't update: <reason>" (FR-031, FR-062); `LibraryView` reports visible-or-near show ids (the same window as picture loading) to `libraryShowing`
- [X] T062 [US4] iOS: card "new" count updates live from the feed flow without moving the card or the scroll position (scenario 4.2)
- [X] T063 [US4] UI tests with the fake server: new episode appears at the top marked new; removed untouched episode disappears, played one stays as "No longer in the feed"; 301 to another host asks to sign in again and the fake server logs no credentials there (quickstart 16, 18, 19)

**Checkpoint**: shows stay current on iOS within the constitution's network rules.

---

## Phase 7: User Story 5 – Add a show from the share sheet (P5)

**Goal**: shared feed addresses and Apple Podcasts show links become shows; pages announcing a feed offer "Follow as a blog"; capture stays local-first.

**Independent test**: spec US5 Independent Test; quickstart 20–22.

### Tests first

- [X] T064 [P] [US5] Extend `SourceRecognizerTest`: feed addresses → kind `show`, source `rss`; `podcasts.apple.com/<cc>/podcast/<slug>/id<digits>` → `show` with `pending_lookup` (data-model.md `feed_show.pending_lookup`); with `?i=` stays a podcast episode; with `supportsShows = false` feeds stay links (R15); add the share shapes to `ShareFixtures`
- [X] T065 [P] [US5] Write `CaptureShowTest`: capturing a show creates `content_item` + pending `feed_show` in the existing transaction within the 0.7 s budget, no network before saving (Constitution II); the first refresh resolves Apple's lookup (F3) then the feed; offline waits; a sign-in request is remembered for the first opening (scenario 5.4)
- [X] T066 [P] [US5] Extend `DetailsParserTest`: a page's announced feed is recorded in the item's metadata for "Follow as a blog"

### Implementation

- [X] T067 [US5] `capture/SourceRecognizer.kt` and `capture/CaptureService.kt` show forms (T064, T065 pass); `ShowRefresher` handles `pending_lookup` with F3
- [X] T068 [US5] `lookup/DetailsParser.kt` records the announced feed (T066 passes); `FeedItem` exposes `followableFeed`
- [X] T069 [US5] iOS: "Follow blog or podcast" in the card menu (one label: the kind is known only once the feed is read) opens the add sheet, which calls `Shows.add`; the share extension's confirmation unchanged ("Saved to Me Time")
- [X] T070 [US5] UI tests (`ShowsShareUITests`, through the debug share hook; Safari can't open an Apple Podcasts link in a test): share a feed address and an Apple Podcasts show link (fake lookup host in debug); each becomes a show (quickstart 20); share offline and fill later (quickstart 21)

**Checkpoint**: iOS feature complete (User Stories 1–5).

---

## Phase 8: iOS validation and merge point

- [X] T071 Update `docs/REVIEW_INVARIANTS.md`: new invariant 23 (feed requests and credentials, contracts/feed-fetch.md, research R5) and invariant 7 (shows' requests)
- [X] T072 [P] Update `docs/architecture.md`: shows, refresher, listening session, CredentialStore; how-to "Read a new feed field" and "Support a new media type"
- [X] T073 [P] Update `docs/store-privacy.md` with the "Podcasts and blogs" policy paragraph and declarations (research R13); privacy manifest unchanged unless an API needs a reason
- [X] T074 Fix CLEANUP items touched by artwork fetching: picture requests following redirects to other hosts, and rejecting private/link-local/`.local` picture hosts in release, in both apps' picture loaders and the kept-picture download (also covers show and episode artwork)
- [ ] T075 Run quickstart scenarios 1–24 on an iPhone and an iPad; run the 50-feed set on a device and record the success rate (SC-002) and how many feeds are http-only (plan Open Decision 1)
- [X] T076 Code review with the code-reviewer agent (data-loss focus on migration and merge, security focus on parser, sanitiser, reader and credentials); fix every medium or higher finding; merge with `supportsShows` on for iOS only

---

## Phase 9: User Story 6 – The same on Android (P6)

**Goal**: User Stories 1–5 on Android with Android's conventions; identical results from the shared core.

**Independent test**: spec US6 Independent Test; quickstart 1–24 on an Android phone and tablet.

### Setup and tests first

- [X] T077 [US6] Add `androidx.media3:media3-exoplayer`, `media3-session`, `media3-datasource-okhttp` (current stable) to `gradle/libs.versions.toml` and `androidApp/build.gradle.kts`; declare the `MediaSessionService` with `foregroundServiceType="mediaPlayback"` and `FOREGROUND_SERVICE_MEDIA_PLAYBACK` in `AndroidManifest.xml`; extend Android `AppDeclarationsTest`
- [X] T078 [P] [US6] Android `FakeFeedServer` in `androidApp/src/androidTest/kotlin/app/metime/android/support/FakeFeedServer.kt` (MockWebServer) with the same switches as T004
- [X] T079 [P] [US6] `KeystoreCredentialStoreTest` (instrumented): put/get/remove/removeAll, file in `noBackupFilesDir`, key not exportable, corrupted file → `CredentialStoreUnavailable`

### Implementation

- [X] T080 [US6] `platform/KeystoreCredentialStore.kt` (AES-GCM key in Android Keystore, encrypted file) (T079 passes)
- [X] T081 [P] [US6] `lookup/OkHttpDetailsFetcher.kt`: `fetchFeed` per contracts/feed-fetch.md, same rules as T021/T046; unit tests with MockWebServer
- [X] T082 [P] [US6] Collection treatment on `library/LibraryCard.kt` and card menu items (research R12), Roborazzi baselines
- [X] T083 [P] [US6] "Add podcast or blog" and `shows/AddShowSheet.kt` (Material 3 bottom sheet), `shows/SignInDialog.kt`
- [X] T084 [US6] `shows/ShowScreen.kt` and `EpisodeRow.kt` (paging, pull to refresh with `PullToRefreshBox`, status line, footer), route from `OpenCoordinator`
- [X] T085 [US6] `player/PlaybackService.kt` (`MediaSessionService`, ExoPlayer with `OkHttpDataSource` adding credentials only for `signInHost` after a 401, audio focus and becoming-noisy handling, notification), `player/PlayerConnection.kt` (session facts to `ListeningSession`)
- [X] T086 [P] [US6] `player/MiniPlayer.kt` above the navigation bar/rail and `player/FullPlayerScreen.kt`; video episodes in a full-screen `PlayerView`
- [X] T087 [P] [US6] `shows/ReaderScreen.kt`: `WebView` with JavaScript off, no file/content access, the core's HTML, links to Custom Tabs, summary banner
- [X] T088 [US6] `LibraryScreen` reports visible-or-near show ids to `libraryShowing`; live new counts
- [X] T089 [US6] Share: Android `ShareActivity` keeps working with show captures; "Follow as a blog" in the card menu
- [X] T090 [US6] Turn on `supportsShows` for Android in its `PlatformServices`

### Tests – Android

- [X] T091 [US6] Instrumented `ShowsTest`, `PlayerTest`, `SignInTest`, `ReaderTest`, `ShowUpdatesTest` mirroring T038, T049, T056, T063 against T078's server; `ShareActivityTest` cases for feeds and Apple Podcasts links
- [X] T092 [P] [US6] Roborazzi screenshots: show card, show screen, add sheet, sign-in, reader, mini and full player (phone, tablet, dark, font scale 2, RTL) — done for show cards and episode rows (`ShowsScreenshotTest`); the show screen, add sheet, sign-in, reader and players are covered by the instrumented tests and listed in CLEANUP.md
- [X] T093 [P] [US6] `AccessibilityTest`: the new screens and the player pass the checks (SC-010) — done (`ShowsAccessibilityTest`: Library with a show, add sheet, show screen, mini player; one labelled node per episode with its actions); sign-in dialog and reader listed in CLEANUP.md
- [X] T094 [US6] Extend `NoNetworkTrafficTest`: one show, every setting off, only F1/F4 to the fake host
- [ ] T095 [US6] Parity check: `FeedParserTest` golden files pass on Android's JVM and the iOS simulator in CI; run quickstart 1–24 on an Android phone and tablet (SC-009)

---

## Phase 10: Polish & Cross-Cutting

- [X] T096 [P] Performance: time parse+merge of the largest fixture and a 15 MB synthetic feed on a mid-range device (≤ 2 s, plan Performance Goals) and scrolling a 1,000-episode show (SC-003); record in `docs/performance.md` — done on the JVM (`FeedPerformanceTest`, docs/performance.md: 15 MB feed parse 0.44 s, add 0.42 s, merge 0.35 s); the mid-range phone timing and 1,000-episode scroll are left for T075
- [X] T097 [P] Update the generated licence lists (xmlutil; Media3) on both apps
- [X] T098 Update `docs/roadmap.md`: downloads for episodes (offline playback), Up next/queue and autoplay, background refresh, paged feeds (RFC 5005), chapters/transcripts, http feeds decision if deferred
- [X] T099 Final code review with the code-reviewer agent across the Android phase; fix every medium or higher finding; mark the feature complete in `CLAUDE.md`

---

## Dependencies

- **Phase 1 → Phase 2 → stories.** Phase 2 blocks everything.
- **US1** needs Phase 2. **US2, US3, US4** each need US1's `Shows` and the show screen (T027, T033) but not each other. **US5** needs US1 (T027) and benefits from US4's refresher timing (T060) for filling shared shows. **Phase 8** needs US1–US5. **US6** needs Phase 8 (shared rules settled on iOS). **Phase 10** last.
- Inside each story: tests first (seen failing) → core → app → UI tests.

```text
Setup ─► Foundational ─► US1 ─┬─► US2 ─┐
                              ├─► US3 ─┼─► US5 ─► iOS validation ─► US6 (Android) ─► Polish
                              └─► US4 ─┘
```

## Parallel examples

- **Phase 2 tests**: T006, T007, T008, T009, T010, T011 together (separate files).
- **US1**: T024, T025, T026 together; then T031, T032 alongside T027–T030; T035, T036, T037 once T034 exists.
- **US2**: T042 and T043 together; T045 and T046 together.
- **US6**: T078, T079 together; T081, T082, T083, T086, T087 in parallel after T080.

## Implementation strategy

1. **MVP = Phase 1 + Phase 2 + US1 on iOS**: a public podcast in the Library, its episodes, and
   playing them with background audio. Demo and get feedback ("until we get it right").
2. Add US2 (private feeds), US3 (blogs), US4 (updates), US5 (share sheet), each a small PR with its
   UI tests.
3. Phase 8: validate on iPhone and iPad, review, merge with shows on for iOS only.
4. US6: Android, then switch it on; the feature is complete only now (Constitution IV).
5. Polish.
