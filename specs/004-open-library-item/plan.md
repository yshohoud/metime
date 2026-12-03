# Implementation Plan: Open items from the Library

**Branch**: `004-open-library-item` | **Date**: 2026-12-01 | **Spec**: [spec.md](./spec.md)

**Input**: Feature specification from `/specs/004-open-library-item/spec.md`, plus the planning
request: "Design the code in such a way to enable adding support for new apps easily without
having to change existing behavior too much."

## Summary

Tapping a card opens the item. The shared core decides how, through one **source profile** per
app (research R1): the profile says which viewer to use, which app "Open in <app>" goes to, and
how its embedded player talks. Each app has only **two generic viewers**: the platform's in-app
browser (`SFSafariViewController`, Custom Tabs) and an embed viewer (a locked-down web view that
loads a page the core built and forwards its player messages). YouTube and Facebook are profiles
that build embed pages; Instagram, TikTok, X, Threads and Spotify are profiles that only name
their app. A `ViewingSession` in the core turns what the viewers report (shown, hidden, player
messages, closed) into opened, time-spent and finished events, progress and state, with the
spec's rules (2 s, 10 s, time on screen marked estimated). The YouTube viewer follows every
embedding rule found in research R11. Adding a source with an embed is a core-only
change; adding "Open in <app>" for a source is a profile plus two declarations that a test
enforces. No schema change. See [research.md](./research.md).

## Technical Context

**Language/Version**: Kotlin 2.4 (shared core and Android), Swift 6 strict concurrency (iOS), as
in features 001–003

**Primary Dependencies** (new in this feature):

- Android: `androidx.browser:browser` (Custom Tabs, R2) and `androidx.webkit:webkit`
  (`addWebMessageListener`, R4), both current stable.
- iOS: none (system `SafariServices`, `WebKit`).
- Shared: none.

**Storage**: library schema version 2, unchanged; new queries only
([data-model.md](./data-model.md)).

**Testing**: core `kotlin.test` on JVM and the iOS simulator, test-first: profile table test,
opener (http-only, double open, deleted item), sessions with a test clock (visible time, 2 s and
10 s rules, progress cadence, 30-day player-data expiry, ended, replay, live, length update), bridge
parser with recorded and hostile messages, embed HTML escaping, mark finished / not finished.
Android: declarations unit test, Compose and Roborazzi tests for the card menu and viewer states,
instrumented tests (custom-tab intent with Espresso-Intents; embed viewer against a local fake
player page). iOS: Swift Testing for the declarations and view models, XCUITest (tap → in-app
browser), snapshot tests on CI. No-network tests extended on both.

**Target Platform**: iOS/iPadOS 26+, Android 10+ (API 29), phones and tablets

**Project Type**: Mobile app (two native apps, shared Kotlin Multiplatform core)

**Performance Goals**: viewer on screen within 1 s of the tap for 95% (SC-001: the plan is
computed from the row already in memory and the `opened` write runs alongside presentation);
YouTube playing and Facebook post shown within 3 s on a typical connection (SC-002); resume within
5 s (SC-004); Library smoothness unchanged

**Constraints**: nothing loads before an item is opened, no warm-up or prefetch (FR-050); embed
Facebook embed keeps no cookies, YouTube's player keeps the cookies YouTube sets (research R11);
only `http`/`https` opened; no titles, addresses or ids in logs; every YouTube embedding rule in
research R11

**Scale/Scope**: 2 viewers per platform, card tap and menu changes, 8 source profiles, 1 core
service with sessions; libraries of 10,000+ items (no per-item work beyond the one opened)

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-checked after Phase 1 design.*

| Principle / Rule | How this plan complies | Status |
|------------------|------------------------|--------|
| **I. Local-First** | Opening, marking and history work without an account; offline, viewers say so and offer retry; nothing about opening needs a server. | ✅ |
| **II. Capture** | Unchanged. | ✅ (N/A) |
| **III. Privacy** (v2.3.0) | Sends only what opening needs ("Content the user opens"): content loads only when the user opens it, only from the item's source and the addresses its player or embed loads; no warm-up or prefetch; stops on close. The YouTube viewer sends the app identification YouTube requires and leaves YouTube's own cookies as YouTube sets them; the Facebook viewer keeps no cookies; nothing identifies the user or install, and nothing from the library or notes is sent (FR-051, research R11); logs carry kinds and counts. Privacy policy and store declarations updated (FR-054). | ✅ |
| **IV. Parity** | Viewer choice, events, state, progress and fallback order are core rules (profiles, `ViewingSession`); each app only hosts the two viewers. Documented limit: Android without a Custom Tabs browser opens the default browser. | ✅ |
| **V. Test-First** | Core tests written first and seen failing for every R1, R6–R8, R10 rule. No migration. | ✅ |
| **VI. Insights** | `time_spent` is viewer time on screen, marked estimated (YouTube forbids watch time derived from its player, research R11); user-set finished recorded as an event; no nudges. | ✅ |
| **VII. Contract-First** | No server API. Internal contracts written first: [open-api](./contracts/open-api.md), [embed-bridge](./contracts/embed-bridge.md). | ✅ (N/A for sync) |
| **VIII. Separation** | UI forwards taps and viewer facts; `ItemOpener`/`ViewingSession` own the rules; `LibraryItems` owns writes; installed-app checks and web views are platform adapters. Sessions have one owner. | ✅ |
| **IX. Traceability** | Tasks cite FR/SC/R ids; tests use recorded fixtures and a local fake player, never live YouTube or Facebook. | ✅ |
| **X. Security** | Pages and players are untrusted: rendered by the platform browser out of MeTime's context, or in a web view with a CSP, host allow-list, navigation interception, no file access, one origin-restricted message channel with a strict parser; values escaped into the page; only http(s). | ✅ |
| **XI. Errors** | Every can't-show case is a plain message with fallbacks (FR-007); storage failures shown like Delete's; a failed time-spent write is logged by kind and doesn't block closing. | ✅ |
| **Data durability** | No schema change; writes validated. | ✅ |
| **UX** | Platform in-app browsers and native transitions; card menu in each platform's idiom; accessibility rules (FR-061). | ✅ |
| **Simplicity** | Two new Android libraries (justified below); one new abstraction (source profiles), which is what the planning request asks for. | ✅ |
| **Workflow** | Feature branch, PR, CI, code-reviewer pass; CLEANUP items in touched areas fixed. | ✅ |

**Result**: Pass. Post-design re-check: still passes.

## Architecture

```text
 Library card ── tap / "Open" a11y action ──► app: OpenCoordinator
                                                   │ core.opener.open(itemId)
                                                   ▼
 shared core:  ItemOpener ── SourceProfiles.forSource(item.source) ──► SourceProfile
                  │                                                     ├ viewerFor(item) → ViewerPlan
                  │ records "opened"                                    ├ app: ExternalApp?
                  ▼                                                     └ protocol: PlayerProtocol?
              ViewingSession (one per item, single owner)
                  ▲ shown / hidden / playerMessage / close
                  │ → LibraryItems: progress, state, time_spent, finished (Validation)
                  │
 app viewers (source-agnostic):
   ViewerPlan.InAppBrowser ─► iOS SFSafariViewController (+ UIActivity: Open in <app>, Open in browser)
                              Android Custom Tabs (+ menu item: Open in <app>; callbacks: shown/hidden)
   ViewerPlan.Embedded ─────► EmbedViewer: WKWebView / WebView loads EmbedPage.html,
                              CSP + host allow-list, messages → session.playerMessage,
                              other navigations → in-app browser, fallbacks bar
   ViewerPlan.NotOpenable ──► message
   ExternalApps adapter ────► iOS canOpenURL + open(universalLinksOnly) / Android <queries> + setPackage
```

### Adding a new app later (the planning request)

| Goal | Work | Existing code touched |
|------|------|-----------------------|
| "Open in Pinterest" from the in-app browser | `PinterestProfile` (key, `ExternalApp`), register it; add its scheme to `Info.plist` and package to `<queries>` (declarations tests fail until done); the name is a brand, no translation | The registry list only |
| Vimeo playing in MeTime | `VimeoProfile` with `EmbedPage` builder and `PlayerProtocol`, fixtures, table-test rows | The registry list only; no app code |
| A source needing a native player (downloads, local files) | A new `ViewerPlan` case, a viewer per app | `OpenCoordinator`'s `when` gets a case; the two existing viewers don't change |

This how-to goes into `docs/architecture.md`. Recognition and details lookup stay where feature
003 put them; moving them into the profiles is recorded in `docs/roadmap.md` (research R1).

## Project Structure

### Documentation (this feature)

```text
specs/004-open-library-item/
├── spec.md
├── plan.md              # this file
├── research.md          # R1–R10
├── data-model.md        # no schema change; state transitions, events, domain types
├── quickstart.md        # validation scenarios
├── contracts/
│   ├── open-api.md
│   └── embed-bridge.md
├── checklists/requirements.md
└── tasks.md             # /speckit-tasks
```

### Source code (repository root)

```text
shared/src/commonMain/
├── sqldelight/app/metime/db/
│   ├── ContentItem.sq                 # setState, setDuration (setPlayback reused)
│   └── EngagementEvent.sq             # hasTimeSpentAtLeast
└── kotlin/app/metime/core/
    ├── open/
    │   ├── OpenModel.kt               # ViewerPlan, EmbedPage, ExternalApp, OpenResult, ViewerUpdate, Fallback
    │   ├── ItemOpener.kt              # profile lookup, http-only check, opened event, one session per item
    │   ├── ViewingSession.kt          # visible/played time, progress cadence, state rules, close
    │   ├── PlayerEvents.kt            # bridge message parser (contracts/embed-bridge.md)
    │   ├── EmbedHtml.kt               # escaping helpers, CSP builder
    │   └── sources/
    │       ├── SourceProfile.kt       # interface + SourceProfiles registry
    │       ├── WebProfile.kt
    │       ├── YouTubeProfile.kt      # embed page, protocol, app (t=), Shorts aspect
    │       ├── FacebookProfile.kt     # post/video plugin page, unavailable detection, app
    │       └── AppOnlyProfiles.kt     # Instagram, TikTok, X, Threads, Spotify
    ├── feed/LibraryItems.kt           # + markFinished, markNotFinished
    ├── feed/FeedModel.kt, FeedItemMapper.kt   # + state on FeedItem
    └── AppCore.kt                     # + opener, sources
shared/src/commonTest/                  # tests for all of the above; resources/bridge/*.json fixtures

androidApp/src/main/
├── AndroidManifest.xml                # <queries>: packages + CustomTabsService intent; OpenInAppActivity
└── kotlin/app/metime/android/
    ├── open/OpenCoordinator.kt        # open → plan → viewer; Reopened brings it forward
    ├── open/CustomTabsBrowser.kt      # bind session, callbacks, menu items, fallback to default browser
    ├── open/OpenInAppActivity.kt      # trampoline for "Open in <app>" menu items
    ├── open/ExternalApps.kt           # installed check, setPackage launch
    ├── open/EmbedViewerScreen.kt      # WebView host, message listener, nav interception, fallbacks bar
    └── library/LibraryCard.kt, LibraryCardMenu.kt, LibraryScreen.kt  # tap opens; menu: Mark as (not) finished

iosApp/
├── project.yml                        # LSApplicationQueriesSchemes
└── MeTime/Open/
    ├── OpenCoordinator.swift
    ├── InAppBrowser.swift             # SFSafariViewController wrapper + delegate
    ├── AppActivities.swift            # UIActivity: Open in <app>, Open in browser
    ├── ExternalApps.swift
    └── EmbedViewer.swift              # WKWebView host, message handler, navigation policy, fallbacks bar
    (+ Library/LibraryCard.swift, LibraryView.swift: tap opens; context menu items)

docs/
├── REVIEW_INVARIANTS.md               # + 22 (viewers), 7 (nothing loads until opened)
├── architecture.md                    # opening, source profiles, "add a new app" how-to
├── store-privacy.md                   # opening loads from the source / embeds
└── roadmap.md                         # move recognition and lookup into profiles
```

**Structure Decision**: Same layout as features 001–003 (shared core + two native apps). New core
package `open` with a `sources` subpackage; app code under a new `open` folder on each platform.

## Phases

By layer, for orientation; `tasks.md` orders the same work by user story (web links, then YouTube,
then Facebook), and that's the order to build in.

1. **Core, test-first**: profile interface, registry and table test; `ItemOpener` and
   `ViewingSession` with a test clock; mark finished / not finished; bridge parser and HTML
   escaping; YouTube and Facebook profiles with fixtures; `FeedItem.state`.
2. **Android**: card tap and menu; Custom Tabs browser with callbacks and "Open in <app>"; embed
   viewer; `<queries>` and the declarations test; Compose, Roborazzi and instrumented tests;
   no-network test with an opened item.
3. **iOS**: card tap and context menu; `SFSafariViewController` with activities; embed viewer;
   `LSApplicationQueriesSchemes` and the declarations test; Swift Testing, XCUITest, snapshots;
   no-network test.
4. **Docs and privacy**: invariants, architecture how-to, privacy policy and store declarations,
   roadmap entry.
5. **Validation**: quickstart on phones and tablets, the YouTube identification check, Facebook
   plugin fixtures, code review.

## Open Decisions

1. **Facebook "can't show it" detection** is a heuristic (research R5); the fallbacks are always
   visible so a wrong guess never strands the user. Fixtures from the quickstart decide the exact
   thresholds.
3. **YouTube policy points read only in summary** (research R11, *verify*): the 30-day storage
   rule, Made for Kids lookups, API project/credentials, EU consent and branding. Checked against
   the live pages before User Story 2 is built; Made for Kids may need the Data API, which would
   come back to you as a decision.
2. **YouTube error 153 reports**: some developers report the error returning in 2026 even with the
   referrer set (research R4). The quickstart checks it on devices before User Story 2 ships; the
   viewer already treats it as can't-play with fallbacks.

4. **Before the first store release** (decided 2026-12-02): the Made for Kids check through the
   YouTube Data API, the oEmbed question and the YouTube Terms sentence in MeTime's terms of use
   (research R11 verification, `docs/roadmap.md`). Not needed for development builds.

Resolved: YouTube app identification (FR-051 amended 2026-12-01).

## Complexity Tracking

| Item | Why it's needed | Simpler alternative rejected because |
|------|-----------------|--------------------------------------|
| Source profiles + two generic viewers | The planning request: new apps added without touching existing behavior; per-source rules written once for both platforms (Constitution IV). | A screen per source per platform: every new source costs two screens and drifts between platforms. |
| `androidx.browser` | Custom Tabs are Android's in-app browser (FR-011), with menu items and shown/hidden callbacks. | Raw intents can't add "Open in <app>" or report time spent. |
| `androidx.webkit` | `addWebMessageListener` limits the player channel to the page's origin (FR-052). | `addJavascriptInterface` exposes the bridge to every frame, including the embedded player's. |
| Core-built embed pages and a message protocol | Progress, resume and finished need the player's events (US2); one protocol lets new embeds be core-only. | Loading the embed address directly gives no events, so no progress or finished. |
