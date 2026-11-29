# Implementation Plan: Library screen, first iteration

**Branch**: `002-library-screen` | **Date**: 2026-11-29 | **Spec**: [spec.md](./spec.md)

**Input**: Feature specification from `/specs/002-library-screen/spec.md`

## Summary

The Library becomes a feed of everything the user has saved, newest first, as artwork-forward
cards modelled on popular multimedia feed apps: a large 16:9 picture with a length badge and a
progress bar, the source icon beside the title, and a "Kind · Saved 2 days ago" line, each card
tinted with colours taken from its picture. One column on phones, more on tablets. The shared
core adds a keyset-paged `LibraryFeed` that turns library rows into display-ready items (source
icon, length or reading time, progress, relative saved time, notes, availability) and a
`CardColors` cache so each picture's colours are worked out once. Each app shows the feed with its
native lazy grid (Compose + Paging 3; SwiftUI `LazyVGrid`) and loads pictures with its standard
image loader (Coil 3; Nuke), whose 100 MB disk cache lives in MeTime's own cache folder (counted
in Storage, cleared by Erase, never backed up). No schema change. Tapping an item does nothing yet
except explain unavailable items. See [research.md](./research.md).

## Technical Context

**Language/Version**: Kotlin 2.4 (shared core and Android), Swift 6 strict concurrency (iOS),
as in feature 001

**Primary Dependencies** (new in this feature):

- Android: `androidx.paging:paging-compose` 3.5.3, `io.coil-kt.coil3:coil-compose` and
  `coil-network-okhttp` 3.6.3
- iOS: Nuke 13.2.3 (Swift package, source only; 14.0 is too new to adopt)
- Shared: none (uses SQLDelight `coroutines-extensions`, already present)

**Storage**: the existing library (read only, no schema change); picture cache in
`<root>/cache/images` (≤ 100 MB) and card colours in `<root>/cache/palettes`. See
[data-model.md](./data-model.md).

**Testing**: core `kotlin.test` on JVM and the iOS simulator (feed paging, display values,
source catalogue, card colours, cache locations, erase); Compose UI tests with accessibility
checks, Roborazzi screenshots, MockWebServer for pictures; XCUITest with accessibility audits,
snapshot tests (recorded on CI) and a local test server; Android Macrobenchmark and iOS
`XCTOSSignpostMetric` for scrolling.

**Target Platform**: iOS/iPadOS 26+, Android 10+ (API 29), phones and tablets

**Project Type**: Mobile app (two native apps and the shared Kotlin Multiplatform core)

**Performance Goals**: first cards within 1 s of opening the Library with 10,000 items (SC-001);
≤ 1 % janky frames scrolling the full list (SC-002); each picture's colours computed once

**Constraints**: offline-first (pictures from cache when offline); no network beyond the item's own
picture address and feature 001's diagnostics (FR-018, SC-005); WCAG AA on every card; reduced
motion respected; nothing about local files shown (FR-019)

**Scale/Scope**: 1 screen (Library feed) with cards, an unavailable dialog and a load-error state,
in 2 apps; libraries of 10,000+ items

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-checked after Phase 1 design.*

| Principle / Rule | How this plan complies | Status |
|------------------|------------------------|--------|
| **I. Local-First** | Reads the local library only; works offline (pictures from the on-device cache). | ✅ |
| **II. Capture** | Not changed. Items waiting for details show what's known (title falls back as in feature 001). | ✅ (N/A) |
| **III. Privacy & Data Ownership** | No library data leaves the device. Pictures are fetched only from each item's own picture address, with no cookies, referrer or identifiers, and only for cards on or near the screen; the spec's clarification (owner, 2026-11-29) allows this. Cache in `cache/` (excluded from backups, cleared by Erase). | ✅ (see Complexity Tracking) |
| **IV. Parity** | Paging, display values, source catalogue and card colours live once in the core; both apps render the same `FeedItem`. | ✅ |
| **V. Test-First** | Core tests for `LibraryFeed`, `SourceCatalog`, `CardColors` and display rules are written first and seen failing. | ✅ |
| **VI. Private, Honest Insights** | Not affected; progress shown is the stored state, no streaks or nudges. | ✅ (N/A) |
| **VII. Contract-First** | [library-feed-api.md](./contracts/library-feed-api.md) is written before the code. | ✅ |
| **VIII. Separation of Concerns** | UI → `LibraryFeed`/`CardColors` → SQLDelight; image loading and decoding are platform adapters; cache paths come from `AppStorageLocations`. | ✅ |
| **IX. Traceability** | Tasks reference FR/SC ids; tests are deterministic and offline (bundled sample pictures, local test servers). | ✅ |
| **X. Security** | Only `http`/`https` picture addresses; response size and pixel limits; downsampled decoding; debug-only `metime-sample:` scheme compiled out of release (invariant 15). | ✅ |
| **XI. Explicit Errors** | Unavailable items explained; load errors shown with Try again while keeping what's on screen; picture failures fall back to placeholders. | ✅ |
| **Data durability / Performance / UX** | No schema change; keyset paging on an existing index; artwork cards per the Design references and feature 001 identity; adaptive columns. | ✅ |
| **Workflow** | Feature branch, PR, CI, code-reviewer pass, CLEANUP items fixed when touched. | ✅ |

**Result**: Pass. Post-design re-check: still passes; the design adds three app-side
dependencies (Paging, Coil, Nuke) and no new core dependencies or layers.

## Architecture

```text
SwiftUI LibraryView ──┐                         ┌── Compose LibraryScreen
  LibraryFeedModel     │                         │     Paging 3 PagingSource
  Nuke (cache/images)  └──> AppCore.libraryFeed <┘     Coil 3 (cache/images)
                            AppCore.cardColors
                            SourceCatalog
                              └── SQLDelight feed queries (keyset) ── library.db (read only)
```

1. The Library opens → the app asks `libraryFeed.firstPage()`; cards render immediately with kind
   placeholder colours.
2. As cards come on screen the image loader fetches pictures (cache first). On first decode the
   app downsamples to ≤ 128 px and calls `cardColors.learn`; known colours come from
   `cardColors.known` instantly.
3. Near the end of the loaded items the app calls `pageAfter(cursor)`.
4. `libraryFeed.changes` → reload through the first visible item's id (`pagesThrough`), keeping
   the position.

## Project Structure

### Documentation (this feature)

```text
specs/002-library-screen/
├── spec.md
├── plan.md              # this file
├── research.md          # R1–R13
├── data-model.md        # display model, no schema change
├── quickstart.md        # validation scenarios
├── contracts/
│   └── library-feed-api.md
└── tasks.md             # /speckit-tasks
```

### Source code (repository root)

```text
shared/src/commonMain/
├── sqldelight/…/ContentItem.sq        # + feedFirstPage, feedPageAfter, feedCount
└── kotlin/app/metime/core/
    ├── feed/                          # LibraryFeed, FeedItem and display values, SourceCatalog
    ├── color/CardColors.kt            # palette cache (memory + cache/palettes)
    └── platform/PlatformServices.kt   # AppStorageLocations: imageCacheDir, paletteCacheDir

androidApp/src/main/kotlin/app/metime/android/library/
├── LibraryScreen.kt                   # replaces the empty-state-only screen; empty state kept
├── LibraryCard.kt, CardPicture.kt, SourceIcon.kt
├── LibraryPaging.kt                   # PagingSource over LibraryFeed
└── Pictures.kt                        # Coil ImageLoader with cache/images, privacy headers
androidApp/src/debug/…/SamplePictures.kt   # metime-sample: fetcher (debug only)

iosApp/MeTime/Library/
├── LibraryView.swift, LibraryCard.swift, CardPicture.swift, SourceIcon.swift
├── LibraryFeedModel.swift
└── Pictures.swift                     # Nuke pipeline with cache/images, privacy settings
iosApp/MeTime/Debug/SamplePictures.swift   # metime-sample: loader (#if DEBUG)

design/icons/*.svg                     # source and kind glyphs → Android vectors, iOS assets
```

**Structure Decision**: Same three-part layout as feature 001 (shared core + two native apps).
Feed logic is new core package `feed`; each app adds its Library UI files under its existing
`library` folder.

## Phases

1. **Core** (tests first): feed queries and `LibraryFeed`, display values (length, reading time,
   progress, saved-ago, availability), `SourceCatalog`, `CardColors`, cache locations, erase and
   storage coverage of the new folders, richer sample library (R12).
2. **Icons and design**: source and kind glyphs, placeholder art per kind, card design reviewed
   against the Design references.
3. **Android**: Paging source, Coil setup, cards, grid, unavailable dialog, error states, debug
   sample pictures; UI, accessibility, screenshot and picture/privacy tests; scroll benchmark.
4. **iOS**: feed model, Nuke setup, cards, grid, dialog, error states, debug sample pictures; UI,
   audit, snapshot (CI) and picture/privacy tests; scroll performance test.
5. **Polish**: quickstart walk-through on phones and tablets, design review record, code review.

## Open Decisions

- The 24 bundled sample pictures: licence-free images to be picked (public domain or CC0) and
  listed in the licences screen if they need attribution.

## Complexity Tracking

| Item | Why it's needed | Simpler alternative rejected because |
|------|-----------------|--------------------------------------|
| Picture requests to third-party hosts | The spec's cards are artwork-forward (owner's clarification); pictures come from each item's own source. Requests carry no cookies, referrer or identifiers and are limited to cards on or near the screen. | No pictures would contradict the clarified design; proxying through a MeTime server would add a backend and send the user's library to us instead (Constitution I and III). |
| Two image loaders (Coil, Nuke) | Each is the platform standard with LRU disk caches, cancellation and downsampling. | One loader in the shared core would add an HTTP client and image decoding to the core for no user benefit. |
| `metime-sample:` scheme in debug builds | Keeps demos and tests offline and deterministic with real artwork. | Real web addresses in the sample would make tests flaky and send requests during demos. |
