# Implementation Plan: Playlists

**Branch**: `006-playlists` | **Date**: 2026-12-08 | **Spec**: [spec.md](./spec.md)

**Input**: Feature specification from `/specs/006-playlists/spec.md`

## Summary

Playlists build on the `playlist` and `playlist_entry` tables feature 001 created. Schema 3 → 4
rebuilds `playlist_entry` so an entry is a Library item *or* a show episode, with dense positions,
and adds undo and resume columns to `playlist` (research R1). The shared core owns every rule:
names and limits, adding, moving, removing with undo, visibility when items are deleted (R4), and
a pure `PlaylistQueue` that decides where Play starts, what comes next, and what is passed over
(R3). A single `PlaylistPlayback` session turns those rules into steps (listen, watch, open and
wait, wait in the background) that the apps carry out with the players they already have: 005's
episode player, 004's embed viewer and viewers (R2, R6). Progress and events stay with the
existing listening and viewing sessions. Items open as they do from the Library, so the "Open items
in their source app" setting applies; an item handed to another app waits until the user returns
and taps Next. **Android is built first** (spec Clarifications): Media3
gets next and previous through a forwarding player, the embed viewer and reader get a playlist
bar, links get a "Next in playlist" action in Custom Tabs, and the share confirmation becomes a
small card with "Add to playlist" (R7, R8). iOS follows with UI only, because everything else is
shared.

## Technical Context

**Language/Version**: Kotlin 2.4 (shared core and Android), Swift 6 strict concurrency (iOS), as in
features 001–005

**Primary Dependencies**: none new in the core or on iOS. Android: Media3 (from 005) and Custom Tabs
(from 004); a small Compose reorder helper only if it's maintained and permissively licensed (R9),
otherwise drag handled in-house.

**Storage**: library schema 4 (`3.sqm`): `playlist_entry` rebuilt, three `playlist` columns, new
indexes ([data-model.md](./data-model.md)); inbox entry gains `playlistIds`

**Testing**: test-first in the core (`kotlin.test`, JVM and iOS simulator): `PlaylistRules` (names,
limit, duplicates, show refused), `PlaylistsRepository` (dense positions after every change,
visibility through item and show deletion, purge), `PlaylistQueue` (exhaustive cases from R3),
`PlaylistPlayback` (steps, resume place, background waiting, stop when something else plays, with
fake players and a test clock), `FeedMerge` keeping playlist episodes, migration 3→4 with
`library-v1..v3.db`, export `entries`, inbox `playlistIds`. Android: Compose UI tests and Roborazzi
screenshots (light, dark, font 2.0, RTL, tablet) for the Playlists tab, playlist screen, add sheet,
playlist bar and share card; instrumented tests on emulator-5554 for add → play → next across an
embedded test video, a `FakeFeedServer` episode and an article; TalkBack reorder actions;
accessibility checks. iOS phase: Swift Testing, XCUITest, snapshots (CI), as in 005.

**Target Platform**: Android 13+ (API 33) phones and tablets first; then iOS/iPadOS 26+

**Project Type**: Mobile app (two native apps, shared Kotlin Multiplatform core)

**Performance Goals**: next item starts ≤ 3 s after the previous ends (SC-004); a 1,000-entry
playlist opens and scrolls without jank and a move applies at once (SC-005); the share card appears
within 1 s like today's confirmation (SC-003); Library smoothness unchanged

**Constraints**: works offline and without an account (FR-004); no new network requests (FR-053);
YouTube never plays in the background (004 FR-022); items open as from the Library, following
"Open items in their source app", and a hand-off to another app waits for Next in MeTime (R2);
playlist names never logged (R12); the share flow still saves before anything else (Constitution
II)

**Scale/Scope**: 1 migration, ~6 core classes; Android: Playlists tab, playlist screen, add sheet,
playlist bar in 3 viewers, Custom Tabs action, Media3 next/previous, share card; then the same on
iOS. Up to 5,000 entries per playlist, hundreds of playlists.

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-checked after Phase 1 design.*

| Principle / Rule | How this plan complies | Status |
|------------------|------------------------|--------|
| **I. Local-First** | Playlists live in the on-device library, work offline with no account, and survive in the device backup; deleting a playlist never deletes items (FR-003, SC-006). | ✅ |
| **II. Capture** | The share still saves first and confirms within 1 s; "Add to playlist" is an optional extra after saving, and a queued share carries the choice in its inbox entry (R8). | ✅ |
| **III. Privacy** | No new requests or identifiers; playlist names treated as user content, never logged (R12). | ✅ |
| **IV. Parity** | All rules in the core with shared tests. Android ships first with iOS's entry points hidden by a `supportsPlaylists` platform flag, closed in the iOS phase of this feature — see Complexity Tracking. | ⚠️ justified |
| **V. Test-First** | Every core rule above written as a failing test first; migration tested with fixtures; the share flow keeps its per-platform end-to-end test with a playlist case. | ✅ |
| **VI. Insights** | Playing from a playlist records the same per-item events as from the Library (FR-044); the playlist session records nothing of its own. | ✅ |
| **VII. Contract-First** | No server API. Internal contract first: [playlists-api](./contracts/playlists-api.md); export change documented (R10). | ✅ (N/A for sync) |
| **VIII. Separation** | UI renders steps and forwards facts; `Playlists`, `PlaylistQueue`, `PlaylistPlayback` own rules; the repository owns SQL; players stay adapters. One live play-through, single owner. | ✅ |
| **IX. Traceability** | Tasks cite FR/SC/R ids; local test servers and pages only, never live services, in tests. | ✅ |
| **X. Security** | No new input surfaces beyond a name (length-checked, stored as text, never interpolated); Custom Tabs action uses an immutable `PendingIntent` to MeTime's own activity. | ✅ |
| **XI. Errors** | Typed results for every outcome (name problems, full, already there, not found, storage); unplayable items passed over with a message; no catch-alls. | ✅ |
| **Data durability** | Table rebuild with every row copied, backup before migrating, fixtures v1–v3 → v4, a v4 fixture for the next change. | ✅ |
| **UX & accessibility** | Platform patterns (bottom sheets, snackbar undo, drag with screen-reader actions), large text, dark mode, RTL, tablets (FR-051). | ✅ |
| **Simplicity** | No new core dependency; reuses players, viewers, cards and undo patterns. | ✅ |
| **Workflow** | Feature branch, PRs per phase, code review per stage, CLEANUP items in touched areas fixed. | ✅ |

**Result**: Pass with one documented, time-limited deviation (Constitution IV phasing).
Post-design re-check: still passes.

## Architecture

```text
 Library card / episode row / share card ─► Playlists.choices · add · createAndAdd
 Playlists tab ─► Playlists.list (Flow) ─► playlist screen ─► entries (paged) · move · remove · undo
                                                    │
                                                    ▼ Play / Play from the beginning / tap entry
 shared core:  PlaylistPlayback (one live) ── PlaylistQueue (pure: start, next, previous, skip) ──┐
                 │ step (StateFlow)                                                          │
                 ├─ Listen(episodeId) ──► Listening.play ─► app player (Media3 / AVPlayer)   │
                 ├─ Watch(itemId) ──────► ItemOpener (embed, in MeTime) ─► embed viewer      │
                 ├─ OpenAndWait(target) ► reader · embedded post · in-app browser (+ Next)   │
                 ├─ WaitingInBackground ► media controls: "Up next: <title>", paused         │
                 └─ Ended                                                                    │
                 ▲ facts: itemEnded · itemFailed · next · previous(pos) · foreground · stop ─┘
                 progress/events: ListeningSession (005) · ViewingSession (004), per item
 PlaylistsRepository (SQL) ─ playlist · playlist_entry (visible = playlist live AND target live)
 FeedMerge.isUsed += "in a live playlist" (R5) · Export: playlists[].entries (R10) · Inbox: playlistIds (R8)

 Android: ForwardingPlayer (next/previous → PlaylistPlayback) in PlaybackService · playlist bar in
          EmbedViewerActivity / ReaderScreen / embedded posts · Custom Tabs action button · share card
 iOS (later): MPRemoteCommandCenter next/previous · same bars · SFSafariViewController return banner
```

## Project Structure

### Documentation (this feature)

```text
specs/006-playlists/
├── spec.md
├── plan.md              # this file
├── research.md          # R1–R12
├── data-model.md        # schema 4, domain, state transitions
├── quickstart.md        # validation scenarios
├── contracts/
│   └── playlists-api.md # core API to the apps
├── checklists/requirements.md
└── tasks.md             # /speckit-tasks
```

### Source code (repository root)

```text
shared/src/commonMain/
├── sqldelight/app/metime/db/
│   ├── Playlist.sq                        # rebuilt entry table, new columns and queries
│   └── 3.sqm                              # migration 3 → 4
└── kotlin/app/metime/core/
    ├── playlists/
    │   ├── Playlists.kt                   # create, rename, delete, add, move, remove, undo, choices
    │   ├── PlaylistRules.kt               # names, limit, addable targets
    │   ├── PlaylistsRepository.kt         # SQL, dense positions, visibility, purge
    │   ├── PlaylistQueue.kt               # pure play-through rules (R3)
    │   ├── PlaylistPlayback.kt            # one live play-through, steps, resume place (R6)
    │   ├── PlaylistsModule.kt             # wiring into AppCore; start-up purge (R4)
    │   └── PlaylistsModel.kt              # Playlist, PlaylistEntry, results, steps
    ├── shows/FeedMerge.kt                 # isUsed includes playlist entries (R5)
    ├── listen/Listening.kt, open/ItemOpener.kt   # stop a live play-through when something else starts
    ├── capture/CaptureInbox.kt            # playlistIds on queued shares (R8)
    ├── export/                            # playlists[].entries (R10)
    ├── platform/PlatformServices.kt       # supportsPlaylists
    └── AppCore.kt                         # wiring; purge deleted playlists at start-up
shared/src/commonTest/                      # tests for all of the above; fixtures/library-v4.db

androidApp/src/main/kotlin/app/metime/android/
├── playlists/
│   ├── PlaylistsScreen.kt                 # the tab (empty state kept)
│   ├── PlaylistScreen.kt                  # entries, Play, reorder, remove, rename, delete
│   ├── AddToPlaylistSheet.kt              # choices + New playlist (Library, episodes, share)
│   ├── PlaylistBar.kt                     # name, n of m, Previous, Next (viewers, player)
│   └── PlaylistPlaybackDriver.kt          # carries out play-through steps with the players (R7)
├── player/PlaybackService.kt, EpisodePlayer.kt   # ForwardingPlayer next/previous; waiting placeholder
├── open/EmbedViewerActivity.kt, CustomTabsBrowser.kt   # bar; reuse viewer; "Next in playlist" action
├── shows/ReaderScreen.kt, EpisodeRow.kt   # bar; Add to playlist
├── library/LibraryCardMenu.kt             # Add to playlist
└── share/ShareActivity.kt, ShareMessage.kt, ShareSavedCard.kt   # card with "Add to playlist"

iosApp/ (iOS phase)
└── MeTime/Playlists/, Player/ (remote next/previous), Open/ (bars), MeTimeShare/ (button)

docs/
├── REVIEW_INVARIANTS.md                   # playlist invariants (R12)
├── architecture.md                        # playlists and play-through; "add a playlist field" how-to
└── export-format.md                       # entries (R10)
```

**Structure Decision**: Same layout as features 001–005: a new core package `playlists`, an Android
`playlists/` folder that grows from today's empty state, and `Playlists/` on iOS in its phase.

## Phases

`tasks.md` orders the work by user story; this is the layer view.

1. **Core, test-first**: migration 3→4 and fixtures; `PlaylistRules`; repository with positions and
   visibility; `Playlists` API with undo; `PlaylistQueue`; `PlaylistPlayback` with fakes;
   `FeedMerge` rule; inbox `playlistIds`; export `entries`; `supportsPlaylists`.
2. **Android** (User Stories 1–5): Playlists tab and playlist screen; add sheet from the Library
   and episodes; reorder, remove, rename, delete with undo; playback: Media3 next/previous, embed
   viewer bar and chaining, reader and post bar, Custom Tabs action, background waiting; share card;
   Roborazzi, Compose and instrumented tests; accessibility checks.
3. **Docs**: invariants, architecture, export format.
4. **Android validation**: quickstart on a phone and a tablet, code review; merge with
   `supportsPlaylists` on for Android only. Install on the user's Pixel for feedback.
5. **iOS**: the same screens and bars in SwiftUI; `MPRemoteCommandCenter` next/previous; the
   share extension's button within its library window; XCUITests, snapshots; then
   `supportsPlaylists` on for iOS and the feature is complete.

## Open Decisions

1. **iOS lock-screen controls**: iOS shows either skip-interval buttons (15/30) or next/previous
   track buttons, not both. During a playlist, prefer next/previous? Decide in the iOS phase, with
   the user (Android shows both).
2. **What the player shows while a playlist plays** (deferred from clarification): the plan gives a
   playlist bar with name, position, Previous and Next. A full "Up next" list in the player, with
   reordering there, is left out unless the user asks for it after trying the Android build.

## Complexity Tracking

| Item | Why it's needed | Simpler alternative rejected because |
|------|-----------------|--------------------------------------|
| **Constitution IV: Android ships before iOS** (`supportsPlaylists` per platform) | The user chose Android first. All rules are shared, so the gap is UI and player plumbing only, and it closes in the iOS phase of this same feature. | Both at once doubles UI churn while the design settles; a long-lived branch until iOS is done contradicts small PRs. |
| Rebuilding `playlist_entry` | An entry must point at an item or an episode, and SQLite can't change a primary key or drop a constraint in place (R1). | Episodes as Library items breaks 005's guarantee that no Library query lists an episode; a second entry table for episodes makes ordering across both a merge. |
| Core play-through session instead of player queues | One queue must span Media3, the embed viewer and viewers that wait (R6, R7). | Media3's playlist can't hold an embed or an article, and iOS has no equivalent; per-app queues drift. |
| Share card replacing the Android Toast | A Toast can't hold a button (R8). | A notification action is slow and needs a permission; a Snackbar still needs a window. |
