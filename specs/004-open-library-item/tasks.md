# Tasks: Open items from the Library

**Input**: Design documents from `/specs/004-open-library-item/`

**Prerequisites**: [plan.md](./plan.md), [spec.md](./spec.md), [research.md](./research.md),
[data-model.md](./data-model.md), [contracts/open-api.md](./contracts/open-api.md),
[contracts/embed-bridge.md](./contracts/embed-bridge.md), [quickstart.md](./quickstart.md)

**Tests**: Required. Core logic is test-first (Constitution V): write each test task, run it, see
it fail, then implement. App behavior has a UI test on each platform (invariant 14).

**YouTube rule**: MeTime must never break YouTube's embedding rules. Every YouTube task follows
[research.md R11](./research.md#r11-youtube-compliance-the-users-rule-never-break-youtubes-embedding-rules)
and FR-026; T037 checks the points read only in summary before any YouTube viewer code is written,
and T066 checks the finished viewer against every R11 row.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: can run in parallel (different files, no dependency on an unfinished task)
- **[Story]**: US1 web links, US2 YouTube, US3 Facebook
- Core: `shared/src/commonMain/kotlin/app/metime/core/` (tests in `shared/src/commonTest/kotlin/app/metime/core/`)
- Android: `androidApp/src/main/kotlin/app/metime/android/` (unit tests `androidApp/src/test/…`, instrumented `androidApp/src/androidTest/…`)
- iOS: `iosApp/MeTime/` (tests `iosApp/MeTimeTests/`, UI tests `iosApp/MeTimeUITests/`)

---

## Phase 1: Setup

- [X] T001 Add `androidx.browser:browser` and `androidx.webkit:webkit` (current stable) to `gradle/libs.versions.toml` and `androidApp/build.gradle.kts` (plan Complexity Tracking)
- [X] T002 [P] Create the core package skeleton `open/` and `open/sources/` with empty files listed in plan.md Project Structure, and the test package `shared/src/commonTest/kotlin/app/metime/core/open/`
- [X] T003 [P] Create `iosApp/MeTime/Open/` and `androidApp/src/main/kotlin/app/metime/android/open/` folders; add the iOS folder to `iosApp/project.yml` and run `(cd iosApp && xcodegen)`

---

## Phase 2: Foundational (blocks every story)

**Purpose**: source profiles, the opener, sessions and the finished state in the core. Until US2
and US3 switch them, the YouTube and Facebook profiles return the in-app browser plan, so US1 opens
every item.

### Tests first

- [X] T004 [P] Write `open/SourceProfilesTest.kt`: table test pinning the `ViewerPlan` for a fixture list of items covering every source and address shape in `capture/SourceRecognizerTest.kt`; unknown source → `WebProfile`; every `ExternalApp` has a non-empty `iosProbeScheme` and `androidPackage` (data-model.md `ExternalApp.iosProbeScheme`, `ExternalApp.androidPackages`) (research R1, R10)
- [X] T005 [P] Write `open/ItemOpenerTest.kt`: only `http`/`https` with a host and no credentials opens (`content_item.url`, data-model.md; FR-003, research R8); `local_media` → `NotOpenable(LOCAL_FILE_NOT_SUPPORTED_YET)`; unavailable → `NotOpenable(UNAVAILABLE)`; deleted → `NotFound`; one `opened` event per opening; a second `open` while the session is live → `Reopened`, no event (edge case "Opening twice quickly"); storage failure → `Failed` (contracts/open-api.md)
- [X] T006 [P] Write `open/ViewingSessionTest.kt` (test clock): visible time sums shown→hidden intervals only; `time_spent` written on close only when ≥ 2 s, always `is_estimated = 1` (data-model.md Engagement events written; FR-004, SC-007); a page or post becomes `in_progress` when one opening reaches 10 s visible, stays `unplayed` below, a finished item is never changed (data-model.md Item state transitions; FR-042); nothing written after `close`; nothing written for an item deleted while open
- [X] T007 [P] Write `feed/LibraryItemsFinishTest.kt`: `markFinished` sets `finished` and records `finished`; `markNotFinished` → `in_progress` when `content_item.progress_seconds > 0` or a `time_spent` ≥ 10 s exists, else `unplayed`, records nothing, keeps the earlier event; `Unknown` states untouched; storage failures → `ChangeResult.Failed` (data-model.md `content_item.state`; FR-040, FR-041, research R7)
- [X] T008 [P] Extend `feed/FeedItemMappingTest.kt`: `FeedItem.state` carries the stored state, `Unknown` included (contracts/open-api.md)

### Implementation

- [X] T009 Add queries `setState`, `setDuration` to `shared/src/commonMain/sqldelight/app/metime/db/ContentItem.sq` and `hasTimeSpentAtLeast` to `EngagementEvent.sq` (data-model.md New queries; no schema change, no fixture)
- [X] T010 Implement `open/OpenModel.kt`: `ViewerPlan`, `EmbedPage`, `ExternalApp`, `OpenResult`, `ViewerUpdate`, `Fallback`, `NotOpenableReason`, `PlayerErrorKind` (data-model.md Domain types; contracts/open-api.md)
- [X] T011 Implement `open/sources/SourceProfile.kt` (interface + `SourceProfiles` registry), `AppOnlyProfiles.kt` (with `WebProfile`) (Instagram, TikTok, X, Threads, Spotify; data-model.md `ExternalApp.iosProbeScheme` and `ExternalApp.androidPackages` from research R3), and app-only `YouTubeProfile.kt` / `FacebookProfile.kt` returning `InAppBrowser` for now; T004 passes
- [X] T012 Implement `open/ItemOpener.kt` (profile lookup; address check of data-model.md `content_item.url` with `LinkNormalizer.parse`; data-model.md `content_item.deleted_at` → `NotFound`; `opened` through `Validation`, one live session per item under a mutex); T005 passes
- [X] T013 Implement `open/ViewingSession.kt` for browser and post viewers (`shown`, `hidden`, `close`, `appAddress`; data-model.md `content_item.state` transitions); writes through `LibraryItems` on the library dispatcher; T006 passes
- [X] T014 Implement `markFinished` / `markNotFinished` in `feed/LibraryItems.kt`; T007 passes
- [X] T015 Add `state` to `FeedItem` in `feed/FeedModel.kt` and `feed/FeedItemMapper.kt`; T008 passes
- [X] T016 Wire `opener` and `sources` into `AppCore.kt`; append the additions to `specs/001-app-core-settings/contracts/shared-core-api.md`; log only viewer kinds, result cases and error kinds (FR-053, invariant 9)

**Checkpoint**: `./gradlew :shared:allTests detekt ktlintCheck` green.

---

## Phase 3: User Story 1 – Read a saved web link in the app (P1) 🎯 MVP

**Goal**: tapping any available card opens it in the platform's in-app browser, with "Open in
browser", "Open in <app>" when that app is installed, time spent, and Mark as (not) finished on
the card's menu.

**Independent test**: spec US1 Independent Test; quickstart steps 2 and 3.

### Tests first

- [X] T017 [P] [US1] Android declarations unit test `androidApp/src/test/kotlin/app/metime/android/open/AppDeclarationsTest.kt`: the merged manifest's `<queries>` lists every `SourceProfiles.all` `ExternalApp.androidPackages` and the `CustomTabsService` intent (data-model.md `ExternalApp.androidPackages`; research R10)
- [X] T018 [P] [US1] iOS declarations test `iosApp/MeTimeTests/AppDeclarationsTests.swift`: `LSApplicationQueriesSchemes` lists every `ExternalApp.iosProbeScheme` (data-model.md; research R10)
- [X] T019 [P] [US1] Android instrumented test `androidApp/src/androidTest/kotlin/app/metime/android/open/OpenWebLinkTest.kt` (Espresso-Intents): tap a card → Custom Tabs intent for the item's address with the "Open in <app>" menu item only when a fake package is installed; no Custom Tabs browser → `ACTION_VIEW` to the default browser; `opened` recorded; the custom tab is launched within 1 s of the tap (SC-001); closing returns to the same scroll position (FR-001, FR-005, FR-012)
- [X] T020 [P] [US1] Android Compose tests `androidApp/src/androidTest/kotlin/app/metime/android/library/CardMenuTest.kt`: long press shows Mark as finished / Mark as not finished / Delete; the screen-reader actions "Open", "Mark as finished" exist; unavailable cards still explain (FR-001, FR-040)
- [X] T021 [P] [US1] iOS UI test `iosApp/MeTimeUITests/OpenWebLinkUITests.swift`: tap → `SFSafariViewController` shown within 1 s (SC-001); Done → Library at the same position; context menu Mark as finished / not finished; VoiceOver "Open" action (FR-001, FR-005, FR-040)
- [X] T022 [P] [US1] iOS tests `iosApp/MeTimeTests/AppActivitiesTests.swift`: "Open in browser" activity opens the address it's given (the current page); "Open in <app>" activity offered only when `canOpenURL` is true (fake), opens with `universalLinksOnly`, reports failure honestly (FR-006, FR-012, research R2, R3)

### Implementation – Android

- [X] T023 [US1] Add `<queries>` (every data-model.md `ExternalApp.androidPackages`, `CustomTabsService` intent) and the non-exported `OpenInAppActivity` to `androidApp/src/main/AndroidManifest.xml`; T017 passes
- [X] T024 [P] [US1] Implement `open/ExternalApps.kt` (installed check with `getPackageInfo`, launch `ACTION_VIEW` + `setPackage`, `ActivityNotFoundException` → message) (research R3)
- [X] T025 [P] [US1] Implement `open/OpenInAppActivity.kt` trampoline (validates the extra is an https address from the session, launches, finishes)
- [X] T026 [US1] Implement `open/CustomTabsBrowser.kt`: bind `CustomTabsClient` on demand (no `warmup`/`mayLaunchUrl`, FR-050), session callback `TAB_SHOWN`/`TAB_HIDDEN` → `session.shown/hidden`, `addMenuItem("Open in <name>")` when installed, fallback to the default browser, close detection on MainActivity resume (research R2)
- [X] T027 [US1] Implement `open/OpenCoordinator.kt` (calls `core.opener.open`, routes `ViewerPlan`, `Reopened` brings the viewer forward, `NotOpenable`/`Failed` messages) and wire it into `library/LibraryScreen.kt`
- [X] T028 [US1] Card tap opens and menu items in `library/LibraryCard.kt` and `library/LibraryCardMenu.kt` (Mark as finished / Mark as not finished from `FeedItem.state`, screen-reader actions); strings in `androidApp/src/main/res/values/strings.xml`; T019, T020 pass
- [X] T029 [P] [US1] Roborazzi baselines for the card menu states in `androidApp/src/test/kotlin/app/metime/android/screenshots/` (`recordRoborazziDebug`)

### Implementation – iOS

- [X] T030 [US1] Add `LSApplicationQueriesSchemes` (every data-model.md `ExternalApp.iosProbeScheme`) to `iosApp/project.yml` info properties; regenerate; T018 passes
- [X] T031 [P] [US1] Implement `Open/ExternalApps.swift` (`canOpenURL`, `open(_:options: [.universalLinksOnly: true])`)
- [X] T032 [P] [US1] Implement `Open/AppActivities.swift` (`UIActivity` "Open in <app>" and "Open in browser"); T022 passes
- [X] T033 [US1] Implement `Open/InAppBrowser.swift` (`SFSafariViewController` wrapper, delegate `activityItemsFor`, `didFinish` → `session.close`, scene phase → `shown/hidden`) (research R2)
- [X] T034 [US1] Implement `Open/OpenCoordinator.swift` and wire tap, context menu and accessibility actions in `Library/LibraryCard.swift` and `Library/LibraryView.swift`; strings in the String Catalog; T021 passes
- [X] T035 [P] [US1] Snapshot tests for the card context menu states in `iosApp/MeTimeTests/SnapshotTests.swift` (references recorded on CI). *Not possible as written: iOS draws context menus outside the app's view hierarchy, so a snapshot can't capture them; covered by `OpenWebLinkUITests` instead (documented limit, invariant 14).*

### Privacy

- [X] T036 [P] [US1] Extend `androidApp/src/androidTest/kotlin/app/metime/android/privacy/NoNetworkTrafficTest.kt` and `iosApp/MeTimeUITests/NoNetworkUITests.swift`: browsing a Library with web, YouTube and Facebook items makes no request except the card pictures invariant 20 allows: no page, player or embed loads (FR-050, FR-054, SC-006). *Android passes. The iOS test is written but can't run: the iOS no-network UI tests can't open the debug menu, on `main` too (CLEANUP.md, 2026-12-01).*

**Checkpoint**: US1 works on both platforms; every item, including YouTube and Facebook, opens in
the in-app browser. Shippable on its own.

---

## Phase 4: User Story 2 – Watch a saved YouTube video in the app (P2)

**Goal**: YouTube videos play in MeTime's embed viewer, resume, finish, and follow every rule in
research R11.

**Independent test**: spec US2 Independent Test; quickstart step 4.

### Compliance gate (before any YouTube viewer code)

- [X] T037 [US2] Read the live YouTube Developer Policies, Branding Guidelines and revision history for the research R11 rows marked *verify* (30-day storage of player data, Made for Kids lookup, API project/credentials, EU consent, "Open in YouTube" attribution); record the exact wording and outcome in research.md R11. **Stop and ask the user** if any of them needs the Data API, an API key or a consent flow beyond the one-time notice; otherwise drop rows that don't apply and continue *Done 2026-12-02: results in research R11 verification. The Made for Kids check (Data API) is a release TODO, not part of this build (user decision; `docs/roadmap.md`).*

### Tests first

- [X] T038 [P] [US2] Write `open/PlayerEventsTest.kt`: recorded YouTube message sequences (`shared/src/commonTest/resources/bridge/youtube-*.json`) parse to `PlayerEvent`s; hostile inputs (over 1 KB, nested, wrong types, non-finite or huge numbers, unknown `type`) are dropped and counted (contracts/embed-bridge.md)
- [X] T039 [P] [US2] Write `open/EmbedHtmlTest.kt`: escaping for HTML text, attributes and JS strings with hostile values; CSP builder covers only MeTime's page (`script-src`/`frame-src` YouTube hosts) (research R8, R11)
- [X] T040 [P] [US2] Write `open/YouTubeProfileTest.kt`: embed page uses `www.youtube-nocookie.com`, `enablejsapi=1`, `playsinline=1`, `rel=0`, `start`, and `origin` equal to `EmbedPage.baseUrl` (`https://<app id>` lowercased, data-model.md `EmbedPage.baseUrl`); **no other player parameters**; no CSS or script aimed at the player frame; only documented IFrame API calls appear in the page (`playVideo`, `pauseVideo`, `getCurrentTime`, `getDuration`); `EmbedPage.aspectRatio` 9:16 for Shorts, 16:9 otherwise; playlist, channel and Music links → in-app browser; `appAddress` adds `t=`; error 101/150/152/153 → `not_embeddable` fallbacks `OPEN_IN_APP`, `OPEN_IN_BROWSER` (research R4, R11; FR-020, FR-025, FR-026)
- [X] T041 [P] [US2] Extend `open/ViewingSessionTest.kt` for players: progress saved at most every 10 s and at pause, hide, close (`content_item.progress_seconds`, data-model.md; FR-022); the plan's `startAtSeconds` is the saved position for an in-progress item and 0 for unplayed or finished ones (FR-021); a reported length shorter than the saved position caps the position (data-model.md `content_item.progress_seconds`); first saved progress → `in_progress`; `ended` → `finished` + event (FR-023); replay of a finished video starts at 0 and returns to `in_progress`; live (duration 0) saves no progress; a different reported length updates `content_item.duration_seconds`; each player write sets `content_item.metadata` `youtube.playerDataAt` (data-model.md); `time_spent` is still the visible time, never computed from player events (research R11)
- [X] T042 [P] [US2] Write `open/PlayerDataExpiryTest.kt`: YouTube items whose `youtube.playerDataAt` is over 30 days old get `progress_seconds` and `duration_seconds` cleared, state kept; newer ones untouched; other sources untouched (data-model.md `content_item.metadata`; research R11). Skip T042 and T047 if T037 shows the rule doesn't cover these values
- [X] T043 [P] [US2] Write `settings/YouTubeNoticeSettingTest.kt`: `youtube.notice_accepted_at` defaults to absent, stores the acceptance time, survives export and erase rules like other settings (data-model.md `setting` → `youtube.notice_accepted_at`; FR-026)

### Implementation – core

- [X] T044 [US2] Implement `open/PlayerEvents.kt` and `open/EmbedHtml.kt`; T038, T039 pass
- [X] T045 [US2] Implement the embed plan in `open/sources/YouTubeProfile.kt` (data-model.md `EmbedPage.baseUrl`, `EmbedPage.allowedHosts`, `EmbedPage.linkTarget` = `SOURCE_APP_OR_BROWSER`, `EmbedPage.aspectRatio`; refuse the embed plan and fall back to the in-app browser when `AppInfo.appId` is blank, never sending `https://`; page per contracts/embed-bridge.md: IFrame API loaded from YouTube at run time, autoplay requested only by the viewer after it's on screen, no overlays in the page) and its `PlayerProtocol`; T040 passes
- [X] T046 [US2] Add player handling to `open/ViewingSession.kt` (`playerMessage` → data-model.md `content_item.progress_seconds` (capped at a shorter reported length), `content_item.duration_seconds`, `content_item.state`, `content_item.metadata` `youtube.playerDataAt`, `ViewerUpdate`); T041 passes
- [X] T047 [US2] Implement `open/PlayerDataExpiry.kt` (data-model.md `content_item.metadata` `youtube.playerDataAt`), run once per start from `AppCore.kt` after the library opens; T042 passes
- [X] T048 [US2] Register data-model.md `setting` → `youtube.notice_accepted_at` in `settings/SettingsRegistry.kt`; T043 passes

### Tests first – apps

- [X] T049 [P] [US2] Android local fake player page and server for tests `androidApp/src/androidTest/assets/fake-player.html` + `androidApp/src/androidTest/kotlin/app/metime/android/open/FakePlayerServer.kt` speaking contracts/embed-bridge.md (no live YouTube, Constitution IX)
- [X] T050 [P] [US2] Android instrumented test `androidApp/src/androidTest/kotlin/app/metime/android/open/YouTubeViewerTest.kt`: the notice shows before the first video and not again, with working Terms and Privacy links; playback starts only after the viewer is fully on screen; MeTime's bar never intersects the player's bounds; the player is at least 200 × 200 dp on the smallest supported phone in both orientations and at the largest font scale; a navigation from the player goes to the YouTube app when a fake package is installed, else the default browser, never the in-app browser or cancelled; subframe loads aren't filtered; going to the background pauses and coming back doesn't resume; cookies are accepted for this view; a message posted from the player's subframe or from another origin is ignored (FR-052); full screen fills the screen, follows rotation and returns to the viewer (FR-024); close → progress saved and `time_spent` written (FR-022–FR-026, research R11) *Not covered: full screen and rotation (YouTube's own player controls) and no auto-resume after returning; checked by hand in T066.*
- [X] T051 [P] [US2] iOS test page and UI test `iosApp/MeTimeUITests/YouTubeViewerUITests.swift` with a local fake player (reuse `LocalPictureServer.swift`'s approach): the same checks as T050 for iOS, including ignored subframe and other-origin messages and full screen with rotation (`WKWebsiteDataStore.default()`, no PiP) *Covers the notice, fitting and not covering the player, Close returning to the same place, leaving the app pausing and saving, and a frame on another origin being ignored. Not covered: link hand-off (system UI), full screen and rotation (checked by hand in T066).*

### Implementation – Android

- [X] T052 [US2] Implement `open/EmbedViewerScreen.kt` per contracts/embed-bridge.md: `loadDataWithBaseURL` with data-model.md `EmbedPage.baseUrl` (`https://<packageName>` lowercased); `EmbedPage.allowedHosts` only in the page's CSP; links per `EmbedPage.linkTarget`; `addWebMessageListener("metime", setOf(baseUrl))`; main-frame-only navigation filter handing YouTube links to `ExternalApps` (YouTube app) or the default browser; `onCreateWindow` same; cookies and third-party cookies accepted for YouTube; file/content access off; `ON_STOP` → `metime.pause()` and `onPause()`; full screen via `onShowCustomView`; MeTime's bar laid out below or beside the player, never over it; playback requested only after the screen is fully composed; T050 passes
- [X] T053 [US2] Implement the one-time notice `open/YouTubeNotice.kt` (a screen shown before the viewer loads the player, never over it; links to `https://www.youtube.com/t/terms` and `https://policies.google.com/privacy`; Continue stores `youtube.notice_accepted_at`) *The notice is a screen inside the embed viewer (`EmbedViewerScreen.kt`, `Notice`), shown in the player's place before it loads.*
- [X] T054 [US2] Add "YouTube API Services" with both links to `settings/PrivacySection.kt` (always reachable, FR-026)
- [X] T055 [US2] Erase clears YouTube web data (`CookieManager.removeAllCookies`, `WebStorage.deleteAllData`) in `eraseAll` in `androidApp/src/main/kotlin/app/metime/android/MeTimeApplication.kt`; add the check to `androidApp/src/androidTest/kotlin/app/metime/android/settings/YourDataTest.kt`
- [X] T056 [US2] Route `ViewerPlan.Embedded` in `open/OpenCoordinator.kt`; "Open in YouTube" labelled and styled as a YouTube action per T037's branding outcome; strings
- [X] T057 [P] [US2] Roborazzi baselines: viewer bar, can't-play state with fallbacks, notice

### Implementation – iOS

- [X] T058 [US2] Implement `Open/EmbedViewer.swift` per contracts/embed-bridge.md: `WKWebView` with `WKWebsiteDataStore.default()` for YouTube, `allowsInlineMediaPlayback`, `allowsPictureInPictureMediaPlayback = false`, `loadHTMLString(_:baseURL:)` with data-model.md `EmbedPage.baseUrl` (`https://<bundle id>` lowercased), `EmbedPage.allowedHosts` only in the page's CSP, links per `EmbedPage.linkTarget`, one `metime` message handler checked for main frame and origin, main-frame-only navigation policy handing YouTube links to `ExternalApps` or the default browser, `createWebViewWith` same, pause on background with no auto-resume, MeTime's bar outside the player; T051 passes
- [X] T059 [US2] Implement `Open/YouTubeNotice.swift` (same behavior as T053) *In `Open/EmbedViewer.swift` (`EmbedNoticeView`).*
- [X] T060 [US2] Add the YouTube API Services links to `Settings/PrivacySection.swift`
- [X] T061 [US2] Erase clears `WKWebsiteDataStore.default()` data in `eraseAll()` in `iosApp/MeTime/Shell/AppModel.swift`; add the check to `iosApp/MeTimeUITests/YourDataUITests.swift` *Erase clears the data; no automated iOS check (WebKit's store isn't visible to UI tests).*
- [X] T062 [US2] Route `Embedded` in `Open/OpenCoordinator.swift`; switch `YouTubeProfile` from app-only to the embed plan only when both platforms are done (update T004's rows) *YouTube videos open in the embed viewer on both platforms; SourceProfilesTest rows updated.*
- [ ] T063 [P] [US2] Snapshot tests: viewer bar, can't-play state, notice

### Docs and checks

- [X] T064 [P] [US2] Privacy policy text and store declarations in `docs/store-privacy.md`: MeTime uses YouTube API Services; links to YouTube's Terms of Service and Google's Privacy Policy; what opening a video loads and that YouTube sets its own cookies in the video viewer (FR-054, research R11)
- [X] T065 [P] [US2] Add invariant 22 to `docs/REVIEW_INVARIANTS.md`: viewers (contracts/embed-bridge.md) and the YouTube rules of research R11 (identification, no overlays, no player changes, links to app/browser, ads and cookies untouched, autoplay only when visible, no background play, no derived watch time, notice and links, player-data expiry)
- [ ] T066 [US2] Compliance review: walk every row of research R11 against the built viewer on a device of each platform (quickstart step 4, including the error-153 identification check in debug and release builds); record the result in research.md R11; fix any gap before US2 ships

**Checkpoint**: US2 works on both platforms and passes T066.

---

## Phase 5: User Story 3 – See a saved Facebook post in the app (P3)

**Goal**: Facebook posts, videos and reels show in the embed viewer; when they can't, MeTime offers
its in-app browser (where the user can sign in) first, then the Facebook app, then the browser.

**Independent test**: spec US3 Independent Test; quickstart step 5.

### Tests first

- [X] T067 [US3] Record the Facebook plugin's behavior (iframe load, resize height, timing) for public, private and removed posts and reels on a device; save as `shared/src/commonTest/resources/bridge/facebook-*.json` (research R5, quickstart step 5.4) *Not needed after all: MeTime can't see the plugin's content or size (another origin, no SDK), so nothing is detected from it; research R5 (revised) shows the way to MeTime's browser always.*
- [X] T068 [P] [US3] Write `open/FacebookProfileTest.kt`: `post.php` for posts, `video.php` for videos and reels, the item address percent-encoded as one query value and only for Facebook hosts; `EmbedPage.aspectRatio` null (fit content) and `EmbedPage.unavailableAfterMillis` 8,000 (data-model.md `EmbedPage`); recorded sequences → `ready` or `error(unavailable)`; fallbacks in order `OPEN_IN_APP_BROWSER`, `OPEN_IN_APP`, `OPEN_IN_BROWSER`, with `TRY_AGAIN` first for network errors (FR-030, FR-032, contracts/open-api.md) *`unavailableAfterMillis` covers a frame that never loads; there's no "unavailable" detection to test.*
- [X] T069 [P] [US3] Android instrumented test `androidApp/src/androidTest/kotlin/app/metime/android/open/FacebookViewerTest.kt` with a fake plugin page: no cookies kept; messages from the plugin frame or another origin ignored (FR-052); links → in-app browser (FR-031); can't-show → fallbacks prominent, first opens the in-app browser; Mark as finished in the bar (FR-040); close → estimated `time_spent` *Covers no notice, no cookies, MeTime's browser offered and opened (custom tab), links to MeTime's browser, Mark as finished, time on screen.*
- [X] T070 [P] [US3] iOS UI test `iosApp/MeTimeUITests/FacebookViewerUITests.swift`: same checks as T069 with `WKWebsiteDataStore.nonPersistent()` *Covers no notice, MeTime's browser over the viewer, Mark as finished; the non-persistent store isn't visible to UI tests.*

### Implementation

- [X] T071 [US3] Implement the embed plan in `open/sources/FacebookProfile.kt` (data-model.md `EmbedPage.aspectRatio`, `EmbedPage.unavailableAfterMillis`, `EmbedPage.linkTarget` = `IN_APP_BROWSER`; page and protocol per contracts/embed-bridge.md); T068 passes
- [X] T072 [US3] Facebook configuration in `open/EmbedViewerScreen.kt` (cookies off, navigations → in-app browser, fallbacks bar always visible, prominent on `CantShow`); T069 passes
- [X] T073 [US3] Facebook configuration in `Open/EmbedViewer.swift` (non-persistent store, same rules); T070 passes
- [X] T074 [US3] Switch `FacebookProfile` to the embed plan once both platforms pass (update T004's rows); Roborazzi and snapshot baselines for the Facebook states
- [X] T075 [P] [US3] `docs/store-privacy.md`: opening a Facebook item loads Facebook's public embed without cookies; signing in happens only in the in-app browser

**Checkpoint**: US3 works on both platforms.

---

## Phase 6: Polish & Cross-Cutting

- [X] T076 [P] `docs/architecture.md`: opening, source profiles, the two viewers, and the "add a new app" how-to (plan Architecture table), including the YouTube rules every embed must check for its own source's terms
- [X] T077 [P] `docs/roadmap.md`: move recognition and details lookup into source profiles later (research R1)
- [X] T078 [P] `docs/REVIEW_INVARIANTS.md` invariant 7: nothing loads until an item is opened; no Custom Tabs warm-up (FR-050)
- [ ] T079 Extend the no-network tests (T036) with an opened YouTube item: besides card pictures (invariant 20), only YouTube's hosts and what its player loads are contacted, carrying nothing from MeTime but the app identification, and nothing after the viewer closes (FR-050, SC-006, Constitution III v2.3.0) *Needs the live YouTube player and network inspection on a device: part of T082 (quickstart step 6); automated tests use a fake player.*
- [X] T080 Accessibility audits on both platforms for the viewers, notice and card menu: labels, largest text, contrast in light and dark, reduce motion (FR-061, SC-008): extend `androidApp/src/androidTest/kotlin/app/metime/android/a11y/` and `iosApp/MeTimeUITests/AccessibilityAuditUITests.swift`
- [X] T081 Check `CLEANUP.md` and `specs/003-share-to-save/tasks.md` Phase 8 for items in the touched areas (library card, settings, erase) and fix them here *Fixed: card actions after the library closed (CLEANUP, Android delete UI) and links with no browser (LinkRow and the new links). Other items are outside this feature's areas.*
- [ ] T082 Run quickstart.md end to end on phones and tablets of both platforms
- [ ] T083 Measure on a mid-range device of each platform: viewer on screen after a tap (SC-001), YouTube playing and Facebook post shown (SC-002), resume position error (SC-004); record the results in `docs/performance.md` and fix any miss before release
- [X] T084 Code review with the code-reviewer agent against `docs/REVIEW_INVARIANTS.md` (including new 22); fix every medium or higher finding *Done per batch (four reviews and re-reviews); every medium or higher finding fixed; remaining lows in CLEANUP.md.*

---

## Dependencies

```text
Setup (T001–T003) → Foundational (T004–T016) → US1 (T017–T036) ─┬─> US2 (T037–T066)
                                                                 └─> US3 (T067–T075)
US2 and US3 both need US1's OpenCoordinator and card wiring; they don't depend on each other,
except that both edit EmbedViewerScreen.kt / EmbedViewer.swift (whichever comes second adds its
configuration). Polish after the stories it covers.
```

Within US2, T037 (compliance gate) comes before T045 and every app task; T066 comes last.

## Parallel examples

- **Foundational**: T004, T005, T006, T007, T008 together (separate test files); then T009 → T010 → T011–T015 (T011, T014, T015 in parallel after T010).
- **US1**: T017, T018, T019, T020, T021, T022 together; Android T023–T029 alongside iOS T030–T035.
- **US2**: after T037, T038–T043 together; T049–T051 together; Android T052–T057 alongside iOS T058–T063; T064, T065 any time after T037.
- **US3**: T068, T069, T070 together after T067; Android T072 alongside iOS T073.

## Implementation strategy

1. **MVP**: Setup, Foundational, US1. Every item opens in the in-app browser, with Open in browser,
   Open in <app>, time spent and Mark as finished. Ship.
2. **US2**: the compliance gate first (T037); stop for a decision if YouTube's rules need the Data
   API or an API key. Ship only after T066 passes on both platforms.
3. **US3**: Facebook embeds with the sign-in fallback. Ship.
4. Each story's core part is test-first; review batches with the code-reviewer agent between
   stories.
