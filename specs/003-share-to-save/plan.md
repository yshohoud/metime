# Implementation Plan: Save from other apps, and delete items

**Branch**: `003-share-to-save` | **Date**: 2026-11-30 | **Spec**: [spec.md](./spec.md)

**Input**: Feature specification from `/specs/003-share-to-save/spec.md`

## Summary

MeTime becomes a share target on both platforms. A share is first written to a small durable
inbox file, then applied to the library in one transaction by shared core code that pulls out
the link, removes tracking parts, unwraps known outgoing-link wrappers, recognises source and kind
(YouTube, TikTok, Instagram, Facebook, X, Threads, Spotify, podcasts, RSS, web), identifies the
sharing app (reported on Android, inferred otherwise), finds a live duplicate by an identity key,
and either saves a new item or bumps the existing one with another `saved` event. The user gets a
brief, button-less confirmation in each platform's idiom (Android Toast; iOS compact glass card in
a custom Share Extension) within a second. Details (title, picture, length, word count) come
from, in order: the preview the sharing app handed over (kept on the device), the source's public
oEmbed or embed page (including Instagram, Facebook, X and Threads embed pages), iOS's system
link-preview service, and the item's own page (Constitution III v2.2.0). Lookups start straight
away in the background (WorkManager; a background `URLSession` from the iOS extension, then
`BGAppRefreshTask`), with retries and strict privacy rules. Deleting marks an item as deleted:
hidden everywhere at once, Undo for a few seconds, kept complete and still counted by Insights;
permanent removal is the Insights feature's TODO. Library schema 1 → 2. See
[research.md](./research.md).

## Technical Context

**Language/Version**: Kotlin 2.4 (shared core and Android), Swift 6 strict concurrency (iOS app
and the new Share Extension), as in features 001 and 002

**Primary Dependencies** (new in this feature):

- Android: `androidx.work:work-runtime-ktx` (current stable; background lookups, R7). OkHttp
  (already present through Coil) becomes a direct dependency for the lookup fetcher.
- iOS: none (system `BackgroundTasks`, `Network`, `UniformTypeIdentifiers`). New target
  `MeTimeShare` (Share Extension) linking `MeTimeCore`.
- Shared: none (kotlinx-serialization for inbox and oEmbed JSON is already present; HTML scanning
  is hand-written, R6).

**Storage**: library schema version 2 (new columns on `content_item`, new `details_lookup`
table, identity index replaces the URL index) and `<root>/inbox/`. See
[data-model.md](./data-model.md).

**Testing**: core `kotlin.test` on JVM and the iOS simulator (test-first: parser, normalisation,
wrappers, recognition, sharing app, capture/inbox, duplicates and merge, lookup parsing and retry,
delete/undo, export, migration fixture); Android instrumented share-intent tests, WorkManager test
driver with MockWebServer, Compose tests, Roborazzi; iOS Swift Testing for the extension model,
XCUITest sharing from Safari, local test server for lookups, snapshot tests on CI; no-network
tests extended on both.

**Target Platform**: iOS/iPadOS 26+, Android 10+ (API 29), phones and tablets

**Project Type**: Mobile app (two native apps, one Share Extension, shared Kotlin Multiplatform
core)

**Performance Goals**: confirmation within 1 s of choosing MeTime in 95% of saves (SC-001;
the core applies within a 700 ms deadline or falls back to the inbox); title and picture within
10 s for 90% of YouTube, TikTok, Spotify, podcast and website items and 70% of Instagram,
Facebook, X and Threads items, without MeTime being opened (SC-004); delete with no visible wait (SC-010); Library smoothness unchanged
(feature 002 SC-002)

**Constraints**: save before any network use (FR-005); share extension memory limit (~120 MB on
iOS); only the requests in [contracts/details-lookup.md](./contracts/details-lookup.md); no
title, link or text in logs; all lookups best effort under each platform's background limits

**Scale/Scope**: 2 share entry points, 1 confirmation and 1 failure view per platform, delete
action and Undo on the Library, background lookup workers on 2 platforms; 1 migration; libraries
of 10,000+ items

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-checked after Phase 1 design.*

| Principle / Rule | How this plan complies | Status |
|------------------|------------------------|--------|
| **I. Local-First** | Saving, duplicates, delete and undo work offline with no account; the inbox and library are on the device. Delete marks rather than removes. | ✅ |
| **II. Capture** | Platform share sheet on both; zero steps after choosing MeTime (≤ 2 taps after Share); payload durable in the inbox before anything else; confirmation within 1 s; lookups never block; unrecognised links saved as web links. | ✅ |
| **III. Privacy** (v2.2.0) | Lookups only to the item's own address, the source's own public oEmbed or embed address, or iOS's system link-preview service given only the link; no cookies/referrer/identifiers; no other company's preview service, listed in the privacy policy and store declarations, covered by no-network tests (contract + new invariant 21). Shared text and sharing app never leave the device or reach logs. Inbox included in OS backup like the library (invariant 19 entry). | ✅ |
| **IV. Parity** | All parsing, recognition, duplicates, lookup parsing, retry and delete rules in the core; each platform only adapts the share entry, HTTP, background scheduling and its system services. Two documented platform limits (spec Assumptions): iOS can't report the sharing app; only iOS has a system link-preview service. | ✅ |
| **V. Test-First** | Core tests written first and seen failing for every R3–R10 rule; migration fixture; share entry points have an end-to-end test per platform (FR-023). | ✅ |
| **VI. Insights** | Deleted items' history kept and counted; sharing app recorded with its basis so estimates can be labelled; no nudges. | ✅ |
| **VII. Contract-First** | No server API. Internal contracts written first: [capture-api](./contracts/capture-api.md), [details-lookup](./contracts/details-lookup.md), [share-entry](./contracts/share-entry.md). | ✅ (N/A for sync) |
| **VIII. Separation** | Entry points → `CaptureService`; HTTP behind `DetailsFetcher` adapters with explicit timeouts; scheduling behind platform workers; no parsing in UI code. | ✅ |
| **IX. Traceability** | Tasks will cite FR/SC/R ids; tests use saved fixtures and local servers, no live sites. | ✅ |
| **X. Security** | Shared links and fetched pages are untrusted: http(s) only, length limits, credentials rejected, https-only redirects to public addresses, size and time caps, plain-text titles, no script, parameterised queries. | ✅ |
| **XI. Errors** | Every outcome is shown (Saved, already saved, no link, unsupported, out of space, storage error); failed lookups retried then marked; unreadable inbox entries quarantined and reported, never dropped. | ✅ |
| **Data durability** | Versioned migration 1 → 2 with backup, fixture and test (invariants 2–3); identity backfill never merges or drops existing rows. | ✅ |
| **UX: complete, rich items** (v2.2.0) | Every allowed source of a title and picture is tried before a placeholder (R6, R6a, R6b); the remaining gaps (YouTube length, Android without a system preview) are stated in the spec. | ✅ |
| **Accessibility / UX** | Confirmation and failure views announced, scale to the largest text, follow theme, RTL, Reduce Motion; Delete and Undo as screen-reader actions; native idioms per platform. | ✅ |
| **Workflow** | Feature branch, PR, CI, code-reviewer pass with data-loss review of the share flow and persistence; CLEANUP items fixed when touched. | ✅ |

**Result**: Pass. Post-design re-check: still passes. New dependencies: WorkManager (Android) and
a new iOS extension target; justified in Complexity Tracking.

## Architecture

```text
 Other app ── Share ──┐
                      ▼
 Android ShareActivity            iOS MeTimeShare (extension process)
   └─ AppSession core               └─ CaptureCore
          │                                │
          ▼                                ▼
   CaptureService.capture(payload) ──> inbox/<uuid>.json (fsync, rename)
          │  one transaction, ≤ 700 ms
          ▼
   ShareParser → SourceRecognizer → SharingAppDetector → duplicate? → insert / bump
   + saved event + details_lookup row → commit → delete inbox file
          │
          ├─> outcome → Toast / glass card (FR-006a)
          └─> schedule lookup
                Android: WorkManager "details-lookup" ─┐
                iOS: background URLSession (oEmbed) ───┼─> DetailsFetcher (OkHttp / URLSession)
                     BGAppRefreshTask, app foreground ─┘         │
                                                                 ▼
                DetailsLookupService.complete → DetailsParser → Validation → update item
                (or merge a resolved duplicate, or schedule a retry)

 iOS app ⇠ Darwin notification "library-changed" ⇠ extension
     └─ core.libraryChangedElsewhere(): drain inbox, LibraryFeed.changes emits

 Library card ── long press / context menu / a11y action ── Delete
     └─ items.delete(id): deleted_at = now, cancel lookup → card gone → Snackbar / glass Undo
        └─ items.undoDelete(id)
```

## Project Structure

### Documentation (this feature)

```text
specs/003-share-to-save/
├── spec.md
├── plan.md              # this file
├── research.md          # R1–R12
├── data-model.md        # schema v2, inbox, domain types, export additions
├── quickstart.md        # validation scenarios and app matrix
├── contracts/
│   ├── capture-api.md
│   ├── details-lookup.md
│   └── share-entry.md
├── checklists/requirements.md
└── tasks.md             # /speckit-tasks
```

### Source code (repository root)

```text
shared/src/commonMain/
├── sqldelight/app/metime/db/
│   ├── ContentItem.sq                 # new columns, identity index, feed filters, capture/delete queries
│   ├── DetailsLookup.sq               # new table
│   └── migrations/1.sqm               # v1 → v2
└── kotlin/app/metime/core/
    ├── capture/                       # SharePayload, ShareParser, LinkNormalizer, Wrappers,
    │                                  # SourceRecognizer, SharingAppDetector, CaptureInbox,
    │                                  # CaptureService, CaptureCore, IdentityBackfill
    ├── lookup/                        # DetailsLookupService, DetailsParser (oEmbed, HTML scanner),
    │                                  # RetrySchedule, LookupRequest/FetchResponse
    ├── feed/LibraryItems.kt           # + delete, undoDelete
    ├── feed/LibraryFeed.kt            # exclude deleted; changes on external writes
    ├── export/                        # skip deleted items, add deletedItemHistory
    ├── erase/                         # + inbox/
    └── platform/PlatformServices.kt   # inboxDir; busy_timeout on both drivers
shared/src/commonTest/                  # tests for all of the above; fixtures/library-v2.db;
                                        # lookup fixtures (saved oEmbed JSON and HTML per source)

androidApp/src/main/
├── AndroidManifest.xml                # ShareActivity + intent filter; WorkManager initializer
└── kotlin/app/metime/android/
    ├── share/ShareActivity.kt, ShareFailureCard.kt
    ├── share/SharedPreviewReader.kt   # clipData preview image under the share's grant
    ├── lookup/DetailsLookupWorker.kt, OkHttpDetailsFetcher.kt, LookupScheduler.kt
    └── library/LibraryCard.kt, LibraryScreen.kt   # long-press menu, a11y action, Undo Snackbar

iosApp/
├── project.yml                        # + MeTimeShare target (App Group, MeTimeCore), BGTask ids
├── MeTimeShare/                       # ShareViewController (hosts SwiftUI), ShareModel,
│                                      # ConfirmationCard, Info.plist (activation rule), entitlements
└── MeTime/
    ├── Lookup/DetailsLookupRunner.swift, URLSessionDetailsFetcher.swift, BackgroundLookups.swift,
    │   SystemLinkPreview.swift        # LPMetadataProvider (step 3)
    ├── Shell/AppDelegate.swift        # background URLSession events, BGTask registration
    ├── Shell/AppModel.swift           # Darwin notification observer → libraryChangedElsewhere
    └── Library/LibraryCard.swift, LibraryView.swift, UndoCapsule.swift

docs/
├── REVIEW_INVARIANTS.md               # + 21 (details lookups), 19 (inbox and pictures/ backup), 13 (CaptureCore)
├── export-format.md                   # deletedItemHistory, shared fields
├── store-privacy.md, architecture.md  # lookups, share flow, how-to
└── roadmap.md                         # Insights TODO, MeTime embed service TODO (already added)
```

**Structure Decision**: Same layout as features 001 and 002 (shared core + two native apps), plus
one iOS app-extension target. New core packages `capture` and `lookup`; app code under new
`share` and `lookup` folders.

## Phases

By layer, for orientation; `tasks.md` orders the same work by user story, and that's the order to
build in.

1. **Core, test-first**: schema v2 and migration fixture; `ShareParser`, normalisation and
   wrappers; `SourceRecognizer`; `SharingAppDetector`; `CaptureInbox` and `CaptureService`
   (including failure injection for SC-003); duplicates and merge; `DetailsParser` with fixtures
   and hostile inputs; `DetailsLookupService` and retry; delete/undo; feed, export and erase
   changes; `CaptureCore`; identity backfill.
2. **Android**: `ShareActivity` and confirmation; WorkManager worker and OkHttp fetcher; delete
   menu, accessibility action and Undo; instrumented and screenshot tests; no-network test with a
   share.
3. **iOS**: `MeTimeShare` target and confirmation card; background `URLSession`, app-delegate
   handling, `BGAppRefreshTask`, foreground runner; Darwin notification; delete context menu,
   accessibility action, Undo capsule and `UndoManager`; Swift Testing, XCUITest (share from
   Safari), snapshot tests, no-network test.
4. **Docs and privacy**: invariants, export format, store privacy and privacy policy text,
   privacy manifest, architecture how-to.
5. **Validation**: quickstart scenarios on phones and tablets, the app matrix on real devices
   (recording each app's share shape as parser fixtures), code review with the data-loss focus.

## Open Decisions

- **Embed addresses**: the step 2 addresses for Instagram, Facebook, X and Threads come from how
  those sites' own embeds work today, not from documentation. They're confirmed (and fixtures
  saved) in the app matrix before the parsers are finished; any that no longer work are dropped
  and the item falls through to the next step.
- **SC-004's 70% target** for Instagram, Facebook, X and Threads is an estimate; the first app
  matrix run shows whether it's realistic on each platform, especially Android, which has no
  system link-preview service.

Resolved: YouTube cards have no length badge in this feature (accepted); Undo timing as in R10
(accepted).

## Complexity Tracking

| Item | Why it's needed | Simpler alternative rejected because |
|------|-----------------|--------------------------------------|
| Inbox files in front of the library | A share must be durable before anything else and must survive the library being busy or the extension being killed (Constitution II, FR-007). | Writing straight to the library fails or waits when it's being migrated or repaired; applying only later can't report duplicates. |
| iOS Share Extension target with `CaptureCore` | iOS's only share-sheet mechanism; runs in its own process with a memory limit, so it needs a light entry point that skips repair and migration. | Using `AppCore.start()` in the extension would run integrity checks and migrations in a process that can be killed mid-way. |
| WorkManager (Android) | Platform-standard deferrable work with network constraints and backoff, surviving process death (R7). | A coroutine in the app process stops when the process dies, so items saved from other apps wouldn't fill in until MeTime opens. |
| Background `URLSession` + `BGAppRefreshTask` (iOS) | The only ways to fetch after the extension closes and to retry without the app open. | Fetching inside the extension delays the confirmation and is cut off at `completeRequest`. |
| Hand-written HTML scanner | Only meta tags and paragraph text are needed, from untrusted pages, with no script. | A DOM library (Ksoup) adds a dependency and a much larger parsing surface for no user benefit. |
| Four detail sources tried in order (R6) | Constitution v2.2.0 "complete, rich items": sources that restrict their pages need the sharing app's preview, embed pages or the system service to show a picture. | One request to the item's page leaves Instagram, Facebook, X and Threads cards without pictures. |
| `pictures/` folder of kept pictures | Every item's picture is item data (FR-015b), so pictures never go missing offline or when a source's addresses expire. | Relying on `cache/images` loses pictures whose addresses expire (Meta, TikTok); keeping only those was rejected as a premature optimisation that treats sources differently. |
| Duplicate merge after short-link resolution | Short links (TikTok, Spotify) only reveal their identity after a redirect; without merging, SC-003 fails. | Resolving short links before saving would need the network before the save (Constitution II). |
