# Tasks: Library screen, first iteration

**Input**: Design documents from `/specs/002-library-screen/`

**Prerequisites**: [plan.md](./plan.md), [spec.md](./spec.md), [research.md](./research.md),
[data-model.md](./data-model.md), [contracts/library-feed-api.md](./contracts/library-feed-api.md),
[quickstart.md](./quickstart.md)

**Tests**: Included. Constitution V requires tests first for core logic, and the project owner
asked for automated tests on every feature. Each test task is written before its implementation
and must be seen failing first.

**Organization**: by user story (spec.md): US1 see everything newest first, US2 large library
smoothly, US3 looks great and works for everyone. All three are P1; US1 is the MVP.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: can run in parallel (different files, no dependency on unfinished tasks)
- **[Story]**: US1, US2 or US3

## Path Conventions

- Shared core: `shared/src/commonMain/kotlin/app/metime/core/`, tests in
  `shared/src/commonTest/kotlin/app/metime/core/` (`coreTest/` below)
- SQL: `shared/src/commonMain/sqldelight/app/metime/db/`
- Android: `androidApp/src/main/kotlin/app/metime/android/`, debug-only code in
  `androidApp/src/debug/kotlin/app/metime/android/`, tests in `androidApp/src/androidTest/…` and
  `androidApp/src/test/…`
- iOS: `iosApp/MeTime/`, tests in `iosApp/MeTimeTests/` and `iosApp/MeTimeUITests/`

---

## Phase 1: Setup (Shared Infrastructure)

**Purpose**: dependencies, design assets and sample data the stories build on.

- [X] T001 Add `androidx.paging:paging-compose` 3.5.3, `io.coil-kt.coil3:coil-compose` and `coil-network-okhttp` 3.6.3 to `gradle/libs.versions.toml` and `androidApp/build.gradle.kts`; add the Nuke 13.2.3 Swift package (product `Nuke`, source package) to the MeTime target in `iosApp/project.yml` and regenerate with `xcodegen` (plan.md Technical Context)
- [X] T002 [P] Draw MeTime's own monochrome source and kind glyphs as SVG in `design/icons/` (`youtube`, `tiktok`, `instagram`, `facebook`, `x`, `threads`, `spotify`, `podcast`, `rss`, `web`, `your-files`, `generic-video`, `generic-podcast`, `generic-link`, `generic-file`, `generic`), plus a placeholder illustration per kind in `design/illustrations/` (research.md R7); no copies of company logos — Done without separate placeholder illustrations: a card with no picture shows its kind's glyph large on the kind's colours (simpler, consistent with the source icons).
- [X] T003 [P] Extend `scripts/convert-illustrations.py` to convert `design/icons/*.svg` into Android vector drawables (`androidApp/src/main/res/drawable/icon_source_*.xml`) and iOS template image sets (`iosApp/MeTime/Resources/Assets.xcassets/Source-*.imageset`), and run it
- [X] T004 [P] Pick 24 licence-free (public domain or CC0) pictures of varied colour and subject, resize to 640 × 360 JPEG, add them to `design/sample-pictures/` with a `SOURCES.md` listing origin and licence of each (plan.md Open Decisions, research.md R12) — Done with original generated artwork (`scripts/generate-sample-pictures.py`), CC0, instead of downloaded photos: no third-party licences, deterministic, varied colours.

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: the shared-core feed every story renders. ⚠️ No UI work starts until this phase is done.

### Tests (write first, must fail)

- [X] T005 [P] Write `coreTest/feed/LibraryFeedTest.kt`: the first page holds the 60 newest items; `pageAfter` continues without gaps or repeats across a 10,000-item library; items with equal `saved_at` are ordered by `id` descending and stay stable across calls; an item inserted during paging appears in the first page only; `pagesThrough(anchor)` returns every item up to and including the anchor's position, also when the anchor item itself was removed; `next` is null at the end; an empty library gives an empty first page (FR-001, FR-002, contracts/library-feed-api.md)
- [X] T006 [P] Write `coreTest/feed/FeedItemMappingTest.kt` covering data-model.md `FeedItem.length` (duration; reading time for articles from `metadata.word_count` at 225 wpm, min 1; none for negative, > 100 h or missing), `FeedItem.progress` (unplayed → None; in progress → fraction clamped to 0–1, or unknown without a length; finished), `FeedItem.savedAgo` (just now, minutes, hours, days below 7, then a date; future times count as just now), `FeedItem.hasNotes`, `FeedItem.availability` (reason by kind), `FeedItem.pictureAddress` (`https` kept; `http` rewritten to `https`; other schemes dropped; `metime-sample:` and `http://127.0.0.1`/`localhost` kept only when debug test pictures are allowed) and `FeedItem.kind` (an unknown kind from a newer version maps to `Unknown`)
- [X] T007 [P] Write `coreTest/feed/SourceCatalogTest.kt` for data-model.md `SourceInfo.icon` and `SourceInfo.isKnown`: every known key (including `instagram`, `x`, `threads`) maps to its icon, matching is case-insensitive, unknown keys fall back to the generic icon for the item's kind (research.md R7)
- [X] T008 [P] Write `coreTest/color/CardColorsTest.kt`: `learn` returns AA palettes and persists them under `AppStorageLocations.paletteCacheDir`; `known` returns them from memory and, after a restart, from disk; an unreadable cache file is ignored and replaced; bad pixels fall back to `forKind`; `forKind` returns a stable palette per kind (data-model.md `CardColors cache entry`, research.md R6)
- [X] T009 [P] Extend `coreTest/erase/EraseServiceTest.kt` and `coreTest/storage/StorageUsageServiceTest.kt` so files under `AppStorageLocations.imageCacheDir` and `paletteCacheDir` are counted by Storage and removed by Erase, and Erase clears `CardColors`' memory cache so `known` returns null afterwards (FR-009a)

### Implementation

- [X] T010 Add read-only queries `feedFirstPage(limit)`, `feedPageAfter(savedAt, id, limit)` (keyset on `saved_at DESC, id DESC`) and `feedCount()` with an `EXISTS` note flag to `shared/src/commonMain/sqldelight/app/metime/db/ContentItem.sq`; confirm `./gradlew :shared:verifySqlDelightMigration` passes (data-model.md "What the Library reads", research.md R1)
- [X] T011 Add `imageCacheDir` and `paletteCacheDir` to `AppStorageLocations` in `core/platform/PlatformServices.kt` (data-model.md Files)
- [X] T012 [P] Implement `FeedItem`, `SourceInfo`, `SourceIcon`, `ItemLength`, `Progress`, `SavedAgo`, `Availability` and `FeedCursor` in `core/feed/FeedModel.kt` and the row-to-item mapping in `core/feed/FeedItemMapper.kt`, following data-model.md `FeedItem.pictureAddress`, `FeedItem.length`, `FeedItem.progress`, `FeedItem.savedAgo`, `FeedItem.hasNotes`, `FeedItem.availability`, `FeedItem.kind` and `FeedItem.cursor`
- [X] T013 [P] Implement `SourceCatalog` in `core/feed/SourceCatalog.kt` (data-model.md `SourceInfo.icon`, `SourceInfo.isKnown`)
- [X] T014 Implement `LibraryFeed` (`firstPage`, `pageAfter`, `pagesThrough(anchor: FeedCursor)`, `changes` via SQLDelight query listeners on `content_item` and `note`) in `core/feed/LibraryFeed.kt`, running every read on the library thread, and expose it as `AppCore.libraryFeed` (contracts/library-feed-api.md, research.md R1–R2)
- [X] T015 Implement `CardColors` (`known`, `learn`, `forKind`, `clear`; 500-entry memory LRU; JSON files in `paletteCacheDir`, following data-model.md `CardColors cache entry.key` and `CardColors cache entry.palettes`) in `core/color/CardColors.kt`, expose it as `AppCore.cardColors`, and call `clear()` from `core/erase/EraseService.kt` before the cache folders are deleted (contracts/library-feed-api.md, research.md R6) — `clear()` is called from `AppCore.eraseAll` (it owns `cardColors`), before `EraseService` deletes `cache/`.
- [X] T016 Regenerate the debug sample library in `shared/src/commonTest/kotlin/app/metime/core/fixtures/FixtureGenerator.kt` with the variety in research.md R12: every kind and known source plus unknown ones, all three progress states, notes on some items, a few unavailable items, articles with `word_count`, long, right-to-left and mixed-script titles, equal `saved_at` pairs, and about a third of items with `metime-sample:<name>` pictures from T004
- [X] T017 [P] Add a debug-only "Add sample item" action to the debug menus (`androidApp/src/debug/kotlin/app/metime/android/debug/DebugMenu.kt`, `iosApp/MeTime/Debug/DebugMenu.swift`) that inserts one new item through the core, for testing live updates (quickstart.md §2) — Uses the new `AppCore.items.add(NewItem)` (validated; capture will reuse it), so `LibraryFeed.changes` fires as it would for a real save.

**Checkpoint**: T005–T009 pass on JVM and the iOS simulator; the shared-core API matches the contract.

---

## Phase 3: User Story 1 - See everything I've saved, newest first (Priority: P1) 🎯 MVP

**Goal**: the Library shows every saved item newest first as artwork-forward cards with picture,
length badge, progress bar, source icon, title, details row, notes mark and unavailable state.

**Independent Test**: load the sample library, open the Library, and check every item appears
once, newest first, with its details; tap an unavailable item; erase and see the empty state
(quickstart.md §1).

### Tests for User Story 1 (write first, must fail)

- [X] T018 [P] [US1] Write Android UI tests in `androidApp/src/androidTest/kotlin/app/metime/android/library/LibraryScreenTest.kt`: newest-first order of the first cards; each card shows picture or placeholder, length badge, source icon, title and details row; in-progress and finished states; notes mark; unavailable card dims and its tap shows `dialog_unavailable`; tapping an available card does nothing; empty library shows `empty_library` (FR-001–FR-008, FR-013, FR-014; contracts UI table)
- [X] T019 [P] [US1] Write iOS UI tests in `iosApp/MeTimeUITests/LibraryUITests.swift` covering the same cases as T018
- [X] T020 [P] [US1] Write Android picture tests in `androidApp/src/androidTest/kotlin/app/metime/android/library/LibraryPicturesTest.kt` with MockWebServer on `127.0.0.1` (items seeded through the core in-process): only cards on or near the screen request pictures; requests carry no cookies, `Referer` or identifying headers; a failing or oversized picture shows the placeholder; pictures seen once still show offline; erasing while a picture is downloading leaves `cache/images` empty and the Library shows no old pictures (FR-009, FR-009a, FR-018, SC-005)
- [X] T021 [P] [US1] Write iOS picture tests in `iosApp/MeTimeUITests/LibraryPicturesUITests.swift` with a local test server on `127.0.0.1` in the test runner, launching the app with the picture-test library from T024, covering the same cases as T020 — The erase-mid-download case runs as an app-hosted unit test (`MeTimeTests/PicturesTests.swift`, with the same local server), since a UI test can't look inside the app's storage.

### Implementation for User Story 1

- [X] T022 [P] [US1] Configure the Android image loader in `androidApp/src/main/kotlin/app/metime/android/library/Pictures.kt`: Coil `ImageLoader` with OkHttp (no cookie jar, no `Referer`, neutral user agent), disk cache at `imageCacheDir` capped at 100 MB, memory cache, only the addresses the core hands out (`FeedItem.pictureAddress`), 5 MB response and 4,096 px limits, downsampling to the card size; cleartext allowed only to `127.0.0.1`/`localhost` through a debug-only `androidApp/src/debug/res/xml/network_security_config.xml`; in `MeTimeApplication.eraseAll`, before the core erase runs, cancel picture requests and clear the memory and disk caches (research.md R5) — Coil 3.6 has no max-bitmap option; pictures are decoded at the card's size instead, which bounds memory the same way. The loader belongs to the session and is shut down in `AppSession.closeAndWait`, which every erase and restart goes through.
- [X] T023 [P] [US1] Configure the iOS image pipeline in `iosApp/MeTime/Library/Pictures.swift`: Nuke `ImagePipeline` with an ephemeral `URLSession` (no cookies), `DataCache` at `imageCacheDir` with a 100 MB `sizeLimit`, only the addresses the core hands out, the same size limits and downsampling; plain `http` to localhost is allowed for tests only in Debug, by a build phase in `iosApp/project.yml` that adds `NSAppTransportSecurity › NSAllowsLocalNetworking` to the built product's `Info.plist` when `CONFIGURATION` is `Debug` (the shared `MeTime/Info.plist` never contains it); in `Shell/AppModel.swift`'s erase, before the core erase runs, cancel picture requests and remove all cached images (research.md R5) — The local-networking exception is added to the built Info.plist by the Debug-only "Bundle sample library" build phase. Pictures decode as ImageIO thumbnails at most 1,200 px a side.
- [X] T024 [P] [US1] Add debug-only `metime-sample:` picture loading from the bundled pictures (T004): a Coil fetcher in `androidApp/src/debug/kotlin/app/metime/android/library/SamplePictures.kt` with the pictures as debug assets, and a Nuke data loader in `iosApp/MeTime/Debug/SamplePictures.swift` under `#if DEBUG` with the pictures in a debug-only resource folder; add a debug-only launch argument `-picture-test-library <base address>` (iOS `Shell/BuildOverrides.swift`) that loads a small library whose pictures point at the given local address, for T021; add their names to `scripts/check-release-*.sh` markers, and make `scripts/check-release-ios.sh` fail if the release app's `Info.plist` contains `NSAllowsLocalNetworking` or any other `NSAppTransportSecurity` exception and `scripts/check-release-android.sh` fail if the release manifest references a network security config allowing cleartext (research.md R12, invariant 15) — The iOS picture-test library is a launch argument named `-metime-picture-test-library`, like the other test arguments.
- [X] T025 [P] [US1] Implement the Android card in `androidApp/src/main/kotlin/app/metime/android/library/LibraryCard.kt`, `CardPicture.kt` and `SourceIcon.kt`: 16:9 picture with length badge, progress bar and unavailable overlay; source icon beside a title of up to 3 lines; details row with kind and saved time (localised from `SavedAgo`); notes mark; card tinted from `CardColors` (placeholder colours until known); after first decode, downsample to ≤ 128 px and call `cardColors.learn` off the main thread; items from the user's folders show only their saved title, never a file name or path (FR-005–FR-010, FR-019)
- [X] T026 [P] [US1] Implement the iOS card in `iosApp/MeTime/Library/LibraryCard.swift`, `CardPicture.swift` and `SourceIcon.swift` with the same anatomy and colour behaviour as T025
- [X] T027 [US1] Implement `LibraryScreen` in `androidApp/src/main/kotlin/app/metime/android/library/LibraryScreen.kt` and `LibraryPaging.kt`: a Paging 3 `PagingSource` over `LibraryFeed.firstPage`/`pageAfter`, a `LazyVerticalGrid` with adaptive columns (min 320 dp, max 480 dp), stable keys, the feature 001 empty state when the library is empty, and the unavailable dialog (`dialog_unavailable`); wire it into `shell/MeTimeShell.kt` in place of the empty-state-only Library (FR-001–FR-003, FR-013, FR-014, research.md R3–R4, R9) — The Library's pages live in `AppSession.library` with their own scope, which `closeAndWait` cancels first (otherwise paging's collector kept restarts and erases from finishing; regression test in `LibraryScreenTest`). This also covers T034's session-scoped state.
- [X] T028 [US1] Implement `LibraryView` and `LibraryFeedModel` in `iosApp/MeTime/Library/LibraryView.swift` and `LibraryFeedModel.swift`: page window loading the next page when a card near the end appears, `LazyVGrid` with `.adaptive` columns, empty state, unavailable alert; wire it into `Shell/ShellView.swift` (same requirements as T027)
- [X] T029 [P] [US1] Add localised strings for source names, kind names, saved-time phrases ("Saved just now", "Saved %d h ago", "Saved %d days ago", "Saved %@"), reading time ("%d min read"), length and the unavailable reasons in `androidApp/src/main/res/values/strings.xml` and `iosApp/MeTime/Resources/Localizable.xcstrings`

**Checkpoint**: T018–T021 pass; the Library shows the sample library correctly on both platforms.

---

## Phase 4: User Story 2 - Move through a large library smoothly (Priority: P1)

**Goal**: the 10,000-item library opens fast, scrolls smoothly, keeps its place when switching
areas, updates live without jumping, and reports read errors without losing what's shown.

**Independent Test**: with the sample library, open the Library, fling to the bottom and back,
switch areas and return, add an item from the debug menu (quickstart.md §2).

### Tests for User Story 2 (write first, must fail)

- [X] T030 [P] [US2] Write Android tests in `androidApp/src/androidTest/kotlin/app/metime/android/library/LibraryPositionTest.kt`: scroll position kept after switching to Playlists and back; an item added while the Library is open appears at the top without moving the visible cards; removing the first visible item keeps the position on its neighbours; a read error on a later page shows `banner_feed_error` and keeps the cards; a first-page error shows `screen_feed_error`; Try again recovers (FR-004, FR-012, research.md R10–R11) — Position and live-update cases are in `LibraryScreenTest` (written with the batch 2 review fixes); error cases in `LibraryPositionTest`.
- [X] T031 [P] [US2] Write iOS tests in `iosApp/MeTimeUITests/LibraryPositionUITests.swift` covering the same cases as T030, using a debug simulation for read errors
- [X] T032 [P] [US2] Write the Android scroll benchmark in `androidApp/benchmark/src/main/kotlin/app/metime/benchmark/LibraryScrollBenchmark.kt` (fling through the sample library; `FrameTimingMetric`, counting frames that miss their deadline as dropped frames; time to first page) (FR-011, SC-001, SC-002, research.md R13)
- [X] T033 [P] [US2] Write the iOS performance test in `iosApp/MeTimeUITests/LibraryPerformanceTests.swift` (`XCTOSSignpostMetric.scrollingAndDecelerationMetric` and a time-to-first-page signpost) (FR-011, SC-001, SC-002)

### Implementation for User Story 2

- [X] T034 [US2] Keep the Library's grid state and Paging flow in a session-scoped holder in `androidApp/src/main/kotlin/app/metime/android/library/LibraryState.kt` so switching areas restores position (FR-012) — Done in batch 2 (`AppSession.library`, own scope).
- [X] T035 [US2] Invalidate the Android `PagingSource` on `LibraryFeed.changes` and restore position on the first visible item's cursor via `pagesThrough` in `LibraryPaging.kt`; refresh saved-time labels when the app returns to the foreground and once a minute while the Library is visible (FR-004) — Reloads use `FeedKey.Through(first visible)` → `pagesThrough`; labels also refresh every minute while visible and on returning to the app.
- [X] T036 [US2] Add live updates to `LibraryFeedModel.swift`: collect `changes` while the Library is on screen, reload through the first visible item's cursor, keep `ScrollPosition`; refresh labels on return to the foreground and once a minute while visible (FR-004, FR-012) — The scroll position is per window (`LibraryView` state), not in the shared model; change watching and the minute refresh are separate tasks.
- [X] T037 [P] [US2] Add the load-error banner and screen with Try again to both apps (`library/LibraryErrors.kt`, `Library/LibraryErrors.swift`) and debug simulations of a failing page read on both platforms (research.md R11, Constitution XI) — Debug simulation: Android debug setting `simulate_feed_error` (first|later, one-shot); iOS `-metime-simulate-feed-error`.
- [ ] T038 [US2] Add time-to-first-page trace sections and signposts to `LibraryScreen.kt` and `LibraryView.swift`, run both benchmarks on a real device, record the numbers in a new `docs/performance.md` and the PR description, and tune (prefetch distance, picture decode size) until SC-001 and SC-002 hold — **Partly done (2026-11-29):** trace section and signpost added, both benchmarks run, numbers in `docs/performance.md`. First cards are far inside 1 s. Frame drops can't be judged on the emulator (5–22 %, noisy); measuring and tuning on reference devices is still open.

**Checkpoint**: T030–T033 pass; the benchmarks meet SC-001 and SC-002 on the reference devices.

---

## Phase 5: User Story 3 - Looks great and works for everyone (Priority: P1)

**Goal**: the Library follows feature 001's identity and the Design references, with full
accessibility, right-to-left, largest text, reduced motion, and more columns on tablets.

**Independent Test**: walk the Library with each accessibility setting on both platforms, on a
phone and a tablet; run the audits and screenshot tests (quickstart.md §3).

### Tests for User Story 3 (write first, must fail)

- [X] T039 [P] [US3] Write Android accessibility tests in `androidApp/src/androidTest/kotlin/app/metime/android/library/LibraryAccessibilityTest.kt`: accessibility checks on the Library; each card is one element whose label reads title, kind, source, length, progress, saved time, notes, unavailable in that order; source icons have names; no colour fade when animations are off (FR-017, SC-004, contracts UI table) — `LibraryAccessibilityTest`; the crossfade under reduced motion is a `snap` (not separately tested).
- [X] T040 [P] [US3] Add Library screens to `androidApp/src/test/kotlin/app/metime/android/screenshots/ShellScreenshotTest.kt`: cards of every kind and state (picture, placeholder, in progress, finished, notes, unavailable, unknown kind), phone and tablet widths, light, dark, font scale 2.0 and RTL, with recorded baselines — In its own `LibraryCardScreenshotTest` (same variants as the shell screenshots), with placeholder pictures for stable images.
- [X] T041 [P] [US3] Extend `iosApp/MeTimeUITests/AccessibilityAuditUITests.swift` to audit the Library with the sample library (top and end of the list), and add a VoiceOver-label test in `iosApp/MeTimeUITests/LibraryUITests.swift` for the card order in FR-017 (SC-004)
- [X] T042 [P] [US3] Add Library snapshots to `iosApp/MeTimeTests/SnapshotTests.swift` (same matrix as T040, fixed data), recorded on CI with `record_snapshots` — Compared on CI only (like the other snapshots); record the references once with the iOS workflow's `record_snapshots`.
- [X] T043 [P] [US3] Add an adaptive-columns test to `androidApp/src/androidTest/kotlin/app/metime/android/shell/AdaptiveLayoutTest.kt` and `iosApp/MeTimeUITests/AdaptiveLayoutUITests.swift`: one column on phones, two or more on tablets in both orientations (FR-016) — Android: `LibraryCardScreenshotTest.columnsFollowTheWidth` (Robolectric, phone and tablet widths) instead of an emulator test; iOS: `AdaptiveLayoutUITests.testTheLibraryUsesTheWidth`.

### Implementation for User Story 3

- [X] T044 [P] [US3] Make each Android card one accessibility element with the FR-017 label, mirrored layout in RTL, titles in their own text direction, and the largest font scale without clipping, in `library/LibraryCard.kt` — Titles wrap fully from font scale 1.5 (the audit's clipped-text finding on iOS; same rule on Android).
- [X] T045 [P] [US3] Make each iOS card one accessibility element with the FR-017 label, Dynamic Type at accessibility sizes (details row wraps under the title), RTL mirroring, in `Library/LibraryCard.swift` — Titles wrap fully at accessibility sizes (the Library audit reported clipped titles at three lines).
- [X] T046 [P] [US3] Add the colour cross-fade from placeholder to picture colours with no motion under reduced motion, and card entrance motion consistent with feature 001's `entrance`, on both platforms (FR-015) — Colour fade done on both; no separate entrance motion for cards (cards scroll in continuously; a stagger would replay on every scroll).
- [X] T047 [US3] Design pass against the Design references and feature 001 identity: card spacing, corner radii and type from `design/tokens.json` (add card tokens and regenerate), badge and progress-bar styling readable over any artwork; review screenshots on phone and tablet in light and dark — Cards use the existing spacing, radius and type tokens (no new tokens needed). Screenshots reviewed: dark-mode placeholders now use the vivid colour. The human design review is T051.

**Checkpoint**: T039–T043 pass on both platforms; screenshots and snapshots approved.

---

## Phase 6: Polish & Cross-Cutting Concerns

- [X] T048 [P] Update the no-network tests (`androidApp/src/androidTest/kotlin/app/metime/android/privacy/NoNetworkTrafficTest.kt`, `iosApp/MeTimeUITests/NoNetworkUITests.swift`) to walk the Library with the sample library (debug pictures resolve locally): nothing is sent with both privacy settings off (SC-005) — Android `walkingTheSampleLibraryWithBothOffSendsNothing`; iOS `testTheSampleLibrarysPicturesSendNothing` and `testTheRecorderSeesPictureRequests` (batch 2 fixes).
- [X] T049 [P] Update `docs/store-privacy.md` (pictures load from each item's own address with no identifiers; nothing collected), add the same paragraph to the privacy policy text kept in `docs/store-privacy.md` § Privacy policy (create the section if it's missing, for publishing with the real policy page), and add a `CLEANUP.md` release item to publish it with the policy (Constitution III v2.1 "Needed for app functionality") and `docs/architecture.md` (feed package, image loaders and caches) — Policy text in `docs/store-privacy.md` § Privacy policy text; publishing it is the CLEANUP.md release item.
- [X] T050 [P] Update `docs/REVIEW_INVARIANTS.md` if needed: picture requests only to an item's own picture address, only for on-screen cards, no identifiers; picture and palette caches under `cache/` — New invariant 20 (pictures); invariant 15 names the sample-picture source sets.
- [ ] T051 Run every scenario in `specs/002-library-screen/quickstart.md` on a phone and a tablet on both platforms and record the design review (SC-006) and the 5-second recognition test (SC-003) in `docs/design-reviews.md` — **Partly done:** automated coverage of every scenario and the screenshot review are recorded in `docs/design-reviews.md`; the SC-006 design review, the SC-003 recognition test and the hand walk-through need people.
- [X] T052 Review all changes with the code-reviewer agent (split by slice per the five-axis review), fix every medium or higher finding, repeat until none remain, and record lows in `CLEANUP.md`; check `CLEANUP.md` for items in the areas touched and fix them — Reviewed per batch (core; Android and iOS slices; US2; US3 and polish) plus an invariants pass over the whole feature: every medium and high finding fixed; lows fixed where cheap, the rest in CLEANUP.md (feature 002 sections).

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: no dependencies; T002–T004 in parallel after T001 starts.
- **Foundational (Phase 2)**: needs Phase 1 (T016 needs T004). Blocks all stories.
- **US1 (Phase 3)**: needs Phase 2. The MVP.
- **US2 (Phase 4)**: needs US1's screen (T027, T028) to exist.
- **US3 (Phase 5)**: needs US1's cards (T025, T026); can run alongside US2.
- **Polish (Phase 6)**: after the stories.

### Within each phase

Tests first and failing → core types → feed and colours → UI → wiring. Android and iOS tasks
for the same step are independent and can run in parallel.

### Parallel opportunities

- Phase 1: T002, T003 (after T002's first icons), T004.
- Phase 2: all tests T005–T009 together; then T012 and T013 together; T017 alongside.
- US1: T018–T021 together; T022–T026 together; T029 alongside.
- US2: T030–T033 together; T037 alongside T034–T036.
- US3: T039–T043 together; T044–T046 together.

## Parallel Example: User Story 1

```text
# Tests together:
T018 Android LibraryScreenTest   T019 iOS LibraryUITests
T020 Android LibraryPicturesTest T021 iOS LibraryPicturesUITests

# Then pictures and cards together:
T022 Android Pictures.kt  T023 iOS Pictures.swift  T024 sample pictures
T025 Android LibraryCard  T026 iOS LibraryCard
```

## Implementation Strategy

### MVP first (User Story 1)

1. Phase 1 and Phase 2 (core feed, colours, sample data).
2. Phase 3 on both platforms.
3. **Stop and validate**: quickstart.md §1 and §4; demo with the sample library.

### Incremental delivery

1. MVP (US1) → review and demo.
2. US2 (position, live updates, errors, performance) → benchmarks meet SC-001/SC-002.
3. US3 (accessibility, tablets, design pass) → audits and screenshots approved.
4. Polish → quickstart walk-through, design review, code review, PR.

## Notes

- Constitution V: every test task is written first and seen failing.
- No schema change in this feature (data-model.md); `verifySqlDelightMigration` must stay green.
- iOS snapshot references are recorded on CI (`record_snapshots`), not locally.
- Commit after each task or logical group; open the PR when US1 is done so CI runs early.
