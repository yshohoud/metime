# Implementation Plan: Podcasts and blogs from their feeds

**Branch**: `005-podcast-blog-feeds` | **Date**: 2026-12-04 | **Spec**: [spec.md](./spec.md)

**Input**: Feature specification from `/specs/005-podcast-blog-feeds/spec.md`

## Summary

A podcast or blog becomes one Library item, a **show** (a `content_item` of the new kind `show`),
with its feed data in `feed_show` and its episodes in a new `feed_episode` table, so no existing
Library query can ever list an episode (research R1). The shared core does all the rules: it parses
RSS and Atom with a pure-Kotlin pull parser (R2), plans every request and merges each answer in one
transaction (identity, new, kept-when-used, moved feeds; R3, R7), sanitises feed HTML (R10), builds
Basic/Digest sign-in headers from the server's challenge with credentials kept in the platform's
secure store (R5), and runs a `ListeningSession` that turns the player's facts into progress,
finished and measured listening time (R8). Each app adds thin pieces: an add sheet, the show's
screen, a reader (script-free web view), and a native player (iOS: AVPlayer with background audio,
lock-screen controls and a `tabViewBottomAccessory` mini player; Android later: Media3, R9). iOS is
built first; Android follows with UI only, because everything else is shared (R15). Schema 2 → 3.

## Technical Context

**Language/Version**: Kotlin 2.4 (shared core and Android), Swift 6 strict concurrency (iOS), as in
features 001–004

**Primary Dependencies** (new in this feature):

- Shared: `io.github.pdvrieze.xmlutil:core` (pure-Kotlin XML pull parser, R2).
- iOS: none (system `AVFoundation`, `MediaPlayer`, `WebKit`, `Security`).
- Android (User Story 6): `androidx.media3:media3-exoplayer`, `media3-session`,
  `media3-datasource-okhttp` (R9).

**Storage**: library schema 3 (`feed_show`, `feed_episode`, `engagement_event.episode_id`;
[data-model.md](./data-model.md)); credentials in Keychain / Android Keystore via a new
`CredentialStore` adapter (R5)

**Testing**: test-first in the core (`kotlin.test`, JVM and iOS simulator): `FeedParser` against the
50-feed fixture set plus hostile XML (entities, DTDs, huge text, bad encodings), `FeedMerge`
(identity, first fill, new, changed, removed-when-untouched, moved, caps, counts),
`FeedContentSanitizer` (allow-list, URL schemes, caps), `AuthChallenge` (RFC 7617/7616 test
vectors), `ShowRefresher` timing (R11, test clock), `ListeningSession` (resume −5 s, 10 s,
finished window, time spent, one at a time), `SourceRecognizer` show forms, migration 2→3 with the
v1/v2 fixtures, export additions against the JSON schema. iOS: Swift Testing for the player
controller and credential store, XCUITest against `FakeFeedServer` (add, sign in, list, play,
mini player, reader), snapshot tests (CI), no-network test with a show. Android phase: Compose,
Roborazzi, instrumented tests, same fake server.

**Target Platform**: iOS/iPadOS 26+ first; then Android 13+ (API 33), phones and tablets

**Project Type**: Mobile app (two native apps, shared Kotlin Multiplatform core)

**Performance Goals**: show added in ≤ 5 s on a typical connection (US1.1); show's screen from the
library in ≤ 1 s, 1,000 episodes scroll without jank (SC-003; paged list, counts denormalised); play
starts ≤ 3 s (US1.4); a 15 MB feed parsed and merged off the main thread in ≤ 2 s on a mid-range
device; Library smoothness unchanged (one primary-key join per show row)

**Constraints**: https only (R4); credentials only to the feed's own host, after a challenge (R5);
no checks in the background or while closed (R11); nothing in feed content runs script (R10); no
feed addresses, titles or credentials in logs; streaming only, no downloads

**Scale/Scope**: 2 new tables, 1 new column; ~10 core classes; per app: add sheet, show screen,
reader, player + mini player, card treatment, settings-free; up to 1,000 episodes per show (plus older ones the user used)

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-checked after Phase 1 design.*

| Principle / Rule | How this plan complies | Status |
|------------------|------------------------|--------|
| **I. Local-First** | Shows, episodes, states and posts' text live in the library and work offline; checks only add; a failed check keeps everything (FR-062); no account. Playing needs a connection until downloads exist (spec Assumptions). | ✅ |
| **II. Capture** | Shared feed and Apple Podcasts links are saved locally first as `show` items, confirmed within the existing budget; the feed is read afterwards (R6). Unrecognised still saves as a link. | ✅ |
| **III. Privacy** (v2.4.0) | Only the requests in [feed-fetch](./contracts/feed-fetch.md): the feed, Apple's public lookup, artwork, files when played, post pictures when opened; no cookies, referrer or identifiers; checks only for shows on or near the screen or opened (R11). Credentials in Keychain/Keystore, device-only, sent only to the feed's host (R5). Privacy policy and declarations updated (R13). | ✅ |
| **IV. Parity** | All rules in the core with shared tests (parser, merge, sanitiser, auth, sessions, timing). iOS ships first with Android's entry points hidden by `supportsShows` (R15) — see Complexity Tracking. | ⚠️ justified |
| **V. Test-First** | Every core rule above written as a failing test first; migration 2→3 tested with fixtures; the share entry point keeps its per-platform end-to-end test with a feed case. | ✅ |
| **VI. Insights** | Listening time measured by MeTime's own player, `is_estimated = 0`; reader time estimated; events carry `episode_id` under the show; no notifications or nudges (spec Assumptions). | ✅ |
| **VII. Contract-First** | No server API. Internal contracts first: [shows-api](./contracts/shows-api.md), [feed-fetch](./contracts/feed-fetch.md), [feed-format](./contracts/feed-format.md). | ✅ (N/A for sync) |
| **VIII. Separation** | UI forwards actions and player facts; `Shows`, `ShowRefresher`, `FeedMerge`, `ListeningSession` own rules; repositories own SQL; fetchers, players and `CredentialStore` are adapters with timeouts and fakes. One live listening session, single owner. | ✅ |
| **IX. Traceability** | Tasks cite FR/SC/R ids; recorded fixtures and a local fake feed server, never live feeds, in tests. | ✅ |
| **X. Security** | Feeds are untrusted: pull parser without DTD/entities, field validation and caps, HTML allow-list sanitiser, reader with script off and a strict CSP; secrets never in URLs (userinfo stripped on add), logs or exports; https only. | ✅ |
| **XI. Errors** | Typed outcomes for every failure (not a feed, insecure, sign-in failed, gone, too large, offline, unplayable), each with a plain message and next step; no catch-alls; credential store failures surface as "sign in again". | ✅ |
| **Data durability** | Additive migration (2 new tables, 1 nullable column), backup before migrating, fixtures for v1/v2 → v3, a v3 fixture added for the next change. | ✅ |
| **UX** | Native players and system media controls; iOS mini player in the system's tab-bar accessory; collection card uses the content's palette; Dynamic Type, VoiceOver, reduce motion. | ✅ |
| **Simplicity** | One new shared dependency (XML parser) and Media3 on Android, each justified below; no new service or server. | ✅ |
| **Workflow** | Feature branch, small PRs per phase, code-reviewer pass, CLEANUP items in touched areas fixed. | ✅ |

**Result**: Pass with one documented, time-limited deviation (Constitution IV phasing).
Post-design re-check: still passes.

## Architecture

```text
 Add sheet / share sheet ─► Shows.add / CaptureService ─► content_item(kind=show) + feed_show(pending)
                                                            │
 triggers: add · show opened · pull to refresh · Library rows on/near screen & > 4 h old (R11)
                                                            ▼
 shared core:  ShowRefresher ── plans FeedFetch (conditional headers, cap, auth?) ──► app fetcher
                    ▲                                                   (OkHttp / URLSession, F1–F5)
                    │ FeedResponse (status, headers, bytes)                         │
                    └──────────────────────────────────────────────────────────────┘
               FeedParser (xmlutil pull) ─► ParsedFeed ─► FeedMerge (pure) ─► one transaction:
               feed_show (+counts, etag) · feed_episode upserts/removals · card picture keep
               AuthChallenge + CredentialStore (adapter) ─► Authorization header (F8)
               FeedContentSanitizer ─► stored HTML for the reader

 Show screen ─► Shows.show/episodes (Flow, paged) ─► tap episode
                 ├─ audio/video ─► Listening.play ─► PlayPlan.Stream ─► app player
                 │                     ▲ facts: started/position/paused/ended/stopped
                 │                     └─ ListeningSession ─► progress, state, events(episode_id)
                 └─ post / no file ─► Shows.openEpisode ─► reader (web view, script off) or in-app browser

 iOS player: AudioPlayerController (AVPlayer, AVAudioSession .playback, MPNowPlayingInfoCenter,
             MPRemoteCommandCenter, resource-loader auth for the feed host)
             MiniPlayer in TabView.tabViewBottomAccessory · FullPlayerSheet · AVPlayerViewController (video)
 Android (US6): Media3 MediaSessionService + notification · Compose mini player · same core calls
```

## Project Structure

### Documentation (this feature)

```text
specs/005-podcast-blog-feeds/
├── spec.md
├── plan.md              # this file
├── research.md          # R1–R15
├── data-model.md        # schema 3, CredentialStore, state transitions
├── quickstart.md        # validation scenarios
├── contracts/
│   ├── shows-api.md     # core API to the apps
│   ├── feed-fetch.md    # every network request
│   └── feed-format.md   # RSS/Atom mapping
├── checklists/requirements.md
└── tasks.md             # /speckit-tasks
```

### Source code (repository root)

```text
shared/src/commonMain/
├── sqldelight/app/metime/db/
│   ├── FeedShow.sq, FeedEpisode.sq        # new tables and queries
│   ├── EngagementEvent.sq                 # + episode_id
│   ├── ContentItem.sq                     # feed page query joins feed_show
│   └── 2.sqm                              # migration 2 → 3
└── kotlin/app/metime/core/
    ├── shows/
    │   ├── Shows.kt                       # add, show, episodes, mark, sign in, page
    │   ├── ShowRefresher.kt               # triggers, due rules, plans FeedFetch, completes
    │   ├── FeedParser.kt                  # RSS/Atom → ParsedFeed (contracts/feed-format.md)
    │   ├── FeedMerge.kt                   # pure merge rules (R7)
    │   ├── FeedContentSanitizer.kt        # allow-list HTML, text extraction (R10)
    │   ├── FeedDiscovery.kt               # <link rel=alternate> in HTML pages (R6)
    │   ├── AuthChallenge.kt               # Basic/Digest header builder (R5)
    │   ├── ShowsRepository.kt             # SQL for feed_show/feed_episode
    │   └── ShowsModel.kt                  # Show, Episode, ShowSummary, results
    ├── listen/
    │   ├── Listening.kt                   # play(), nowPlaying, one live session
    │   └── ListeningSession.kt            # rules R8
    ├── capture/SourceRecognizer.kt        # feed and Apple Podcasts show links → kind show
    ├── lookup/DetailsParser.kt            # record a page's announced feed (Follow as a blog)
    ├── feed/FeedModel.kt, FeedItemMapper.kt   # FeedItem.show (R12)
    ├── open/                              # OpenResult.Show; ViewingSession accepts an episode
    ├── export/                            # shows and episodes in the export (R14)
    ├── erase/EraseService.kt              # + CredentialStore.removeAll
    ├── platform/CredentialStore.kt        # adapter interface; PlatformServices.supportsShows
    └── library/model/Enums.kt             # ItemKind.Show
shared/src/commonTest/                      # tests for all of the above
└── resources/feeds/                        # 50 recorded feeds + hostile cases; fixtures/library-v3.db

iosApp/
├── project.yml                            # UIBackgroundModes: audio
├── MeTime/Shows/
│   ├── AddShowSheet.swift                 # address, optional sign-in, choose among found feeds
│   ├── ShowView.swift, EpisodeRow.swift   # show's screen, paged list, pull to refresh
│   ├── SignInSheet.swift
│   └── ReaderView.swift                   # WKWebView, JS off, CSP, links → in-app browser
├── MeTime/Player/
│   ├── AudioPlayerController.swift        # AVPlayer, session, interruptions, remote commands
│   ├── NowPlayingInfo.swift
│   ├── AuthenticatingLoader.swift         # AVAssetResourceLoaderDelegate for the feed host
│   ├── MiniPlayer.swift                   # tabViewBottomAccessory
│   ├── FullPlayerSheet.swift
│   └── VideoPlayerView.swift              # AVPlayerViewController
├── MeTime/Platform/KeychainCredentialStore.swift
├── MeTime/Library/LibraryCard.swift       # collection treatment, menu items (R12)
├── Shared/URLSessionDetailsFetcher.swift  # + fetchFeed (F1–F5, F8)
└── MeTimeUITests/ShowsUITests.swift, PlayerUITests.swift, FakeFeedServer

androidApp/ (User Story 6)
└── shows/, player/ (Media3 service), platform/KeystoreCredentialStore.kt, lookup/OkHttpDetailsFetcher.kt (+ fetchFeed)

docs/
├── REVIEW_INVARIANTS.md                   # + 23 (feed requests, credentials), 7 (shows' requests)
├── architecture.md                        # shows, refresher, listening; "add a feed field" how-to
├── export-format.md                       # show and episodes (R14)
└── store-privacy.md                       # podcasts and blogs paragraph (R13)
```

**Structure Decision**: Same layout as features 001–004. New core packages `shows` and `listen`;
new app folders `Shows/` and `Player/` on iOS (and `shows/`, `player/` on Android later).

## Phases

`tasks.md` orders the work by user story; this is the layer view.

1. **Core, test-first**: schema 3 and migration; `FeedParser` with the fixture set; `FeedMerge`;
   sanitiser; `AuthChallenge`; `CredentialStore` interface and fake; `Shows`, `ShowRefresher`,
   `Listening`/`ListeningSession`; recognizer show forms; `FeedItem.show`; export and erase.
2. **iOS** (User Stories 1–5): fetcher `fetchFeed`; Keychain store; card treatment; add sheet; show
   screen; player controller, mini player, full player, video; reader; sign-in; share recognition;
   "Follow as a blog"; XCUITests with `FakeFeedServer`; snapshots; no-network test.
3. **Docs and privacy**: invariants 7 and 23, architecture, export format, store privacy text.
4. **iOS validation**: quickstart on iPhone and iPad, 50-feed run, code review; merge with
   `supportsShows` on for iOS only.
5. **Android** (User Story 6): fetcher `fetchFeed`, Keystore store, Media3 service and
   notification, Compose screens and mini player, Roborazzi and instrumented tests; then
   `supportsShows` on for Android and the feature is complete.

## Open Decisions

1. **http-only feeds** (R4): https only for now. If the 50-feed set shows meaningful http-only
   feeds, choose between leaving them unsupported and an ATS media exception with http feeds
   without credentials.
2. **Self-hosted feeds on a home network** (private addresses such as `192.168.x.x`): blocked in
   release builds like every fetch today (003 rule). Allowing them for feeds the user typed would
   need a decision and the iOS local-network permission prompt.
Resolved: **episode limit** of 1,000 per show, plus older episodes the user used (owner, 2026-12-04; R7).

## Complexity Tracking

| Item | Why it's needed | Simpler alternative rejected because |
|------|-----------------|--------------------------------------|
| **Constitution IV: iOS ships before Android** (`supportsShows` per platform, R15) | The user asked for iOS first "until we get it right". All rules are shared, so the gap is UI and media plumbing only, and it closes in User Story 6 of this same feature. | Building both at once doubles UI churn while the design is still settling; a long-lived branch until Android is done contradicts small PRs. |
| `xmlutil` (shared) | A safe, streaming, multiplatform XML reader so both apps parse identically (R2). | Hand-written XML scanning (entities, CDATA, encodings) is error-prone; two platform parsers drift. |
| Media3 (Android, US6) | Android's own media stack: background playback service, media notification, lock-screen and headset controls (R9). | `MediaPlayer` + hand-made notification: more code, fewer formats, no session integration. |
| New tables instead of child items | Keeps episodes out of every existing Library query by construction (R1). | Child `content_item` rows need a filter in every query; one miss leaks thousands of rows. |
| Core-built sign-in headers | Basic and Digest answered identically on both platforms, credentials only to the feed's host (R5). | Platform handlers differ (and Android needs a Digest library). |
