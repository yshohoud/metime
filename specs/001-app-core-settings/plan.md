# Implementation Plan: App Core & Settings Screen

**Branch**: `001-app-core-settings` | **Date**: 2026-11-28 | **Spec**: [spec.md](./spec.md)

**Input**: Feature specification from `/specs/001-app-core-settings/spec.md`

## Summary

This plan builds MeTime's foundation: a native iOS/iPadOS app (SwiftUI) and a native Android app
(Jetpack Compose with Material 3 Expressive) sharing one **Kotlin Multiplatform core**. The
core owns the on-device library (SQLite via SQLDelight, schema version 1), settings, navigation
state, export, erase, storage usage, a content-color engine that guarantees WCAG AA contrast,
and opt-in diagnostics. The apps provide four adaptive main areas (Library, Playlists, Insights,
Settings) with designed empty states, and a Settings screen with Privacy, Storage, Your data and
About. Everything works offline with no account, and nothing leaves the device unless the user
opts in. No backend is built in this feature. See [research.md](./research.md) for each
decision and the alternatives considered.

## Technical Context

**Language/Version**: Kotlin 2.2+ (shared core and Android), Swift 6 (iOS, strict concurrency)

**Primary Dependencies**:

- Shared: Kotlin Multiplatform, SQLDelight 2.x, kotlinx.coroutines, kotlinx.serialization,
  kotlinx-datetime, Okio (file access), Kermit (logging), a Material Color Utilities port
  (content color), Sentry KMP (opt-in only)
- Android: Jetpack Compose (BOM), Material 3 including the Expressive APIs and
  `material3-adaptive-navigation-suite`, AndroidX Activity/Lifecycle, Compose Navigation
- iOS: SwiftUI, SKIE (Swift-friendly Kotlin API), Sentry Cocoa (opt-in only)

**Storage**: SQLite (WAL mode) in app-private storage, in the App Group container on iOS. Plain
files for backups, quarantine, temporary exports and markers. See [data-model.md](./data-model.md).

**Testing**: `kotlin.test` + kotlinx-coroutines-test (JVM and iOS simulator), SQLDelight
migration verification with fixture databases, JSON Schema validation of exports, Compose UI
tests with accessibility checks and Roborazzi screenshots, Swift Testing + XCUITest with
`performAccessibilityAudit()` and snapshot tests, Android Macrobenchmark and Xcode Instruments
for startup.

**Target Platform**: iOS/iPadOS 26+, Android 13+ (API 33, targeting the latest API), phones and
tablets

**Project Type**: Mobile app (two native apps + shared Kotlin Multiplatform library). No backend
in this feature.

**Performance Goals**: usable Library ≤ 2 s cold start and ≤ 1 s from the background on a
mid-range device (SC-001); no visible jank in navigation; export of 10,000 items in < 30 s
(SC-006)

**Constraints**: fully offline; no network requests with the privacy settings off, and only crash reports and usage diagnostics by default (SC-008, Constitution III v2.0); no data loss
across migrations (SC-005); WCAG 2.1 AA in light and dark (SC-004); reduce-motion and
reduce-transparency respected; flat memory during export (streaming)

**Scale/Scope**: about 10 screens and dialogs (4 main areas, Settings with 4 sections, privacy
disclosures, erase confirmation, startup messages); library schema sized for 10,000+ items with
engagement history

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-checked after Phase 1 design.*

| Principle / Rule | How this plan complies | Status |
|------------------|------------------------|--------|
| **I. Local-First, Account-Optional** | The library is a local SQLite database, the single source of truth. No account, no network on startup. IDs are UUIDs and rows have `updated_at`, so additive sync can come later without a breaking migration. | ✅ |
| **II. Effortless, Lossless Capture** | Capture isn't built here. The schema has `enrichment_status` so later saves can be stored before enrichment. The iOS App Group container lets the future Share Extension write to the same library. | ✅ (prepared) |
| **III. Privacy & Data Ownership** | Diagnostics SDK not initialized until opt-in; consent recorded with a timestamp; scrubbing of library data; JSON export in a published schema; Erase removes everything app-owned. No analytics or ads SDKs. | ✅ |
| **IV. Cross-Platform Parity** | All domain logic (settings, last-area rule, export, erase, migrations, color engine) is written once in the shared core and tested once. Both UIs consume the same [shared-core API](./contracts/shared-core-api.md). | ✅ |
| **V. Test-First for Core Logic** | Core tests are written before implementation, and fail first. Every migration is tested with fixture databases; export is tested against the schema. Sync and share-entry tests apply to later features. | ✅ |
| **VI. Private, Honest Insights** | Insights aren't built here. `engagement_event.is_estimated` is in the schema from day one so estimated figures can be labeled. | ✅ (prepared) |
| **VII. Contract-First Sync API** | No backend in this feature. The internal shared-core API and export schema are written before the code and reviewed as contracts. | ✅ (N/A for server) |
| **VIII. Separation of Concerns** | UI (SwiftUI/Compose) → shared core API → repositories (SQLDelight, files) → platform adapters via `PlatformServices`. `commonMain` cannot import platform APIs. | ✅ |
| **IX. Traceability & Testability** | Spec → plan → tasks → PR chain. All adapters have fakes (clock, files, free space, image pixels, diagnostics); tests are deterministic and offline. On-device logging only (Kermit). | ✅ |
| **X. Security by Design** | No secrets in this feature except the Sentry DSN, injected at build time from CI secrets and never committed. Debug menus compiled out of release builds. URLs validated before storage. No broad storage permissions. Personal data never logged. | ✅ |
| **XI. Explicit Error Handling** | Startup failures are explicit states with honest messages (low storage, migration failed, library recovered). Export and erase return typed results. No catch-all swallowing (enforced by detekt and SwiftLint rules). | ✅ |
| **Platform & Data: Data durability** | Backup before migration, single-transaction migrations, quarantine instead of deletion, and automatic repair of a damaged library into a new one with an honest recovery report (spec Clarifications, research.md R4). | ✅ |
| **Platform & Data: Performance** | Indexed schema; startup checks are `quick_check` only; storage totals computed off the main thread. | ✅ |
| **Platform & Data: User Experience** | SwiftUI with Liquid Glass and Compose with Material 3 Expressive; adaptive navigation; content-color engine with AA guarantees; reduce-motion/transparency; reference-app design review recorded in `docs/`. Brand seed #515EE7. | ✅ |
| **Workflow: Simplicity** | No DI framework, no backend, no extra architecture layers beyond what Principle VIII requires. Three codebases are justified below. | ✅ (see Complexity Tracking) |
| **Workflow: Merge gates** | CI runs shared, Android and iOS tests, lint and static analysis on every PR; code-reviewer agent pass before pushing. | ✅ |

**Result**: Pass. No unjustified violations. Post-design re-check: still passes. The data model,
contracts and quickstart introduced no new dependencies or layers beyond those listed above.

## Architecture

```text
┌──────────────── iosApp (SwiftUI) ───────────────┐  ┌──────────── androidApp (Compose) ────────────┐
│ App shell: TabView (sidebarAdaptable)           │  │ App shell: NavigationSuiteScaffold           │
│ Library / Playlists / Insights empty states     │  │ Library / Playlists / Insights empty states  │
│ Settings: Privacy · Storage · Your data · About │  │ Settings: Privacy · Storage · Your data · About│
│ Theme: palettes → SwiftUI colors, Liquid Glass  │  │ Theme: palettes → M3 Expressive ColorScheme   │
│ Platform adapters (Swift): files, clock, pixels │  │ Platform adapters (Kotlin/Android)            │
└───────────────────────┬─────────────────────────┘  └───────────────────────┬──────────────────────┘
                        │        shared-core API (contracts/shared-core-api.md)│
                        ▼                                                      ▼
┌──────────────────────────── shared (Kotlin Multiplatform) ─────────────────────────────────────┐
│ AppCore (composition root) → StartupState                                                         │
│ Domain: Settings, Area/last-area rule, export model, color engine (WCAG checks)                    │
│ Data: SQLDelight library DB + migrations · SettingsRepository · ExportWriter (streaming JSON)      │
│       EraseService (marker-based) · StorageUsageService · Backup/Quarantine · TolerantReader +     │
│       LibraryRepairer (automatic recovery)                                                         │
│ Adapters (expect/actual): FileSystem, Clock, FreeSpace, AppInfo, DiagnosticsBridge (Sentry)        │
└──────────────────────────────────────────────────────────────────────────────────────────────────┘
```

**Key flows**:

- **Launch**: native app creates `AppCore` → `start()` finishes any pending erase → opens the
  database → integrity check (on failure: quarantine and repair automatically, with progress) →
  backup and migrate if needed → checks free space → returns
  `StartupState` → the UI asks `NavigationStateStore.initialArea()` and shows that area or the
  matching startup message.
- **Privacy opt-in**: toggle → disclosure sheet → confirm → `setCrashReports(true, now)` →
  persisted → `DiagnosticsController.apply()` starts Sentry with the scrubber.
- **Export**: tap Export → `export()` progress → atomic file → system share/save sheet.
- **Erase**: two-step confirmation → `eraseAll()` → `start()` again → first-launch state.

**Visual system**:

- One set of design tokens (type scale, spacing, corner radius, motion durations, `brandSeed`)
  defined in `design/tokens.json` and generated into Swift and Kotlin constants, so both
  platforms share the same brand values while using native components.
- Empty-state illustrations are vector assets shared from `design/illustrations/`, tinted from
  the active palette.
- Motion: Material 3 Expressive motion scheme (Android) and SwiftUI spring animations and
  matched transitions (iOS), all gated on the reduce-motion settings.

## Project Structure

### Documentation (this feature)

```text
specs/001-app-core-settings/
├── plan.md              # This file
├── research.md          # Phase 0: technology decisions
├── data-model.md        # Phase 1: library schema, settings registry, startup states
├── quickstart.md        # Phase 1: build and validation guide
├── contracts/
│   ├── shared-core-api.md            # Core ↔ native UI boundary
│   └── library-export.schema.json    # Export file format v1
├── checklists/
│   └── requirements.md
└── tasks.md             # Phase 2 (/speckit-tasks, not created here)
```

### Source Code (repository root)

```text
shared/                                   # Kotlin Multiplatform core
├── build.gradle.kts
└── src/
    ├── commonMain/
    │   ├── kotlin/app/metime/core/
    │   │   ├── AppCore.kt                # composition root, StartupState
    │   │   ├── platform/                 # PlatformServices + adapter interfaces
    │   │   ├── library/                  # database open, integrity, backup, quarantine, migrations
    │   │   ├── settings/                 # SettingsRepository, registry, defaults
    │   │   ├── navigation/               # Area, NavigationStateStore
    │   │   ├── export/                   # ExportService, streaming JSON writer, salvage export
    │   │   ├── erase/                    # EraseService (marker-based)
    │   │   ├── storage/                  # StorageUsageService
    │   │   ├── color/                    # ContentColorEngine, contrast checks
    │   │   └── diagnostics/              # DiagnosticsController, scrubber
    │   └── sqldelight/app/metime/db/
    │       ├── *.sq                      # tables and queries
    │       └── migrations/               # 1.sqm, 2.sqm, … (future)
    ├── commonTest/                       # unit, migration, export-schema, contrast tests
    │   └── resources/fixtures/           # fixture databases per schema version, sample images
    ├── androidMain/                      # actual adapters (Android files, free space, Sentry Android)
    └── iosMain/                          # actual adapters (App Group container, Sentry Cocoa bridge)

androidApp/
├── build.gradle.kts
└── src/
    ├── main/kotlin/app/metime/android/
    │   ├── MeTimeApplication.kt
    │   ├── MainActivity.kt
    │   ├── shell/                        # NavigationSuiteScaffold, startup messages
    │   ├── library/  playlists/  insights/   # empty states
    │   ├── settings/                     # Privacy, Storage, Your data, About, disclosures, erase
    │   ├── theme/                        # palette → ColorScheme, typography, motion, tokens
    │   └── debug/                        # debug menu (debug source set only)
    ├── main/res/                         # strings, vector illustrations
    ├── androidTest/                      # Compose UI + accessibility tests
    ├── test/                             # Roborazzi screenshot tests
    └── benchmark/                        # Macrobenchmark startup

iosApp/
├── MeTime.xcodeproj
├── MeTime/
│   ├── MeTimeApp.swift
│   ├── Shell/                            # TabView, startup messages
│   ├── Library/  Playlists/  Insights/   # empty states
│   ├── Settings/                         # Privacy, Storage, Your data, About, disclosures, erase
│   ├── Theme/                            # palette → SwiftUI colors, typography, motion, tokens
│   ├── Platform/                         # Swift adapters passed into PlatformServices
│   ├── Debug/                            # debug menu (#if DEBUG)
│   └── Resources/                        # String Catalog, assets, illustrations
├── MeTimeTests/                          # Swift Testing (UI logic, snapshot tests)
└── MeTimeUITests/                        # XCUITest + accessibility audits

design/
├── tokens.json                           # shared brand tokens (incl. brandSeed)
└── illustrations/                        # empty-state vector art

docs/
├── architecture.md                       # this architecture, kept current
├── export-format.md                      # human-readable description of the export schema
└── design-reviews.md                     # SC-009 / SC-010 review records

.github/workflows/
├── shared-android.yml                    # Linux: shared JVM tests, Android build/lint/tests
└── ios.yml                               # macOS: shared iOS tests, iOS build/tests

CLAUDE.md                                 # day-to-day commands and conventions
CLEANUP.md                                # out-of-scope findings
```

**Structure Decision**: three top-level code projects: `shared/` (the Kotlin Multiplatform
core), `androidApp/` and `iosApp/`, plus `design/` for shared brand assets and `docs/` for
durable documentation. There is no `api/` folder until the accounts and sync feature adds the
backend (see [research.md R15](./research.md#r15-sync-backend-not-built-in-this-feature)).

## Phases

- **Phase 0, Research**: complete, see [research.md](./research.md). All Technical Context
  unknowns are resolved.
- **Phase 1, Design and contracts**: complete, see [data-model.md](./data-model.md),
  [contracts/](./contracts/) and [quickstart.md](./quickstart.md).
- **Phase 2, Tasks**: run `/speckit-tasks`. Suggested order, matching the spec's priorities:
  1. Project scaffolding, CI, lint, `CLAUDE.md`
  2. Shared core test-first: schema v1, startup states, settings, navigation rule
  3. P1: app shells, adaptive navigation, empty states, theme and color engine, accessibility
  4. P2: Settings (Privacy with disclosures and diagnostics, Storage, About)
  5. P3: Export, salvage export, Erase
  6. Performance, design review, release hardening

## Open Decisions

| Item | Needed by | Notes |
|------|-----------|-------|
| MeTime logo | Before the design review (SC-009) | Brand seed color decided: **#515EE7** (RGB 81, 94, 231). See research.md R9 |
| Support contact and hosted privacy policy | Before release | Linked from About |
| Sentry DSNs in CI secrets | Before enabling diagnostics in a release | Done in Sentry: organization `yasser-jf` (US region), projects `metime-android` and `metime-ios` (research.md R11). Add each project's DSN as a CI secret (`SENTRY_DSN_ANDROID`, `SENTRY_DSN_IOS`); never commit them |
| PostHog project and API key | A future release | Provider decided: PostHog EU cloud (research.md R11). Product analytics and experiments are a future release, not part of this feature |
| Final app identifiers | Before the first store release | Interim identifiers (to change later): Android application ID and iOS bundle ID `com.shohoud.metime`, App Group `group.com.shohoud.metime`. Kotlin package names (`app.metime.*`) are independent of these and stay as planned |

## Complexity Tracking

| Added complexity | Why needed | Simpler alternative rejected because |
|------------------|------------|-------------------------------------|
| Three codebases (shared KMP + SwiftUI + Compose) | The User Experience rule needs each platform's own UI toolkit and current design language; Principle IV needs domain logic written once | One cross-platform UI toolkit can't deliver native Liquid Glass and Material 3 Expressive; two separate native apps would duplicate migrations, export and color logic |
| Third-party diagnostics SDK (Sentry) | Spec requires opt-in crash reports and usage diagnostics | Building a crash reporter is far more work and risk. The SDK is never initialized without consent, so Principle III holds |
| Debug menu (sample library, clock override, simulated failures) | Needed to validate migration failure, corruption, interrupted erase and the 24-hour rule (quickstart) | Manual device manipulation isn't repeatable. The menu and the sample-library fixture are excluded from release builds (Principle X): the sample library is a fixture database generated by tests and bundled only in debug builds |
| Shared design tokens generated for both platforms | Keeps brand values identical on both platforms (Principle IV) | Hand-copying values drifts over time |
