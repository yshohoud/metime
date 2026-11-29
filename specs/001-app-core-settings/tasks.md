---

description: "Task list for App Core & Settings Screen"
---

# Tasks: App Core & Settings Screen

**Input**: Design documents from `/specs/001-app-core-settings/`

**Prerequisites**: [plan.md](./plan.md), [spec.md](./spec.md), [research.md](./research.md),
[data-model.md](./data-model.md), [contracts/](./contracts/), [quickstart.md](./quickstart.md)

**Tests**: Requested ("include automated tests") and required by Constitution V. Every phase
lists its automated tests first. They MUST be written first and seen to fail before the code
they cover is written. All tests run in CI (T007, T008) and are part of the merge gate.

**Organization**: Tasks are grouped by user story so each story can be built, tested and demoed
on its own.

## Constitution Check

Which tasks enforce each principle of the constitution (v1.5.0). Reviewers check changes
against this table (Constitution Governance).

| Principle / rule | Enforced by |
|------------------|-------------|
| I. Local-First, Account-Optional | T018, T026, T030, T036, T037 (offline, no account), T075, T076 |
| II. Effortless, Lossless Capture | T020 (`content_item.enrichment_status` ready for save-first capture), T032 (App Group container for the future Share Extension) |
| III. Privacy & User Data Ownership | T070, T071, T075–T078, T080, T083, T086 (opt-in diagnostics, scrubbing, store declarations), T094 (no local file references in exports), T097 (full erase) |
| IV. Cross-Platform Parity | T019–T034 (logic written once in the shared core); paired Android/iOS tasks in every story |
| V. Test-First for Core Logic | Every test task, written first and seen to fail; T016, T102 (migrations), T087 (export contract) |
| VI. Private, Honest Insights | T023 (`engagement_event.is_estimated`) |
| VII. Contract-First Sync API | Not in scope (no server); T087, T101 (export contract) |
| VIII. Separation of Concerns | T019 (adapters), T030 (composition root), shared-core API used by all UI tasks |
| IX. Traceability & Testability | T012 (fakes), [USn] labels, T106 (docs kept current) |
| X. Security by Design | T005, T006, T033 (no personal data in logs), T078 (secret injection), T105 (no debug code or secrets in release), T007 (dependency updates) |
| XI. Explicit Error Handling | T005, T006 (lint rules against swallowed errors), T017, T028 (only the corruption error is caught), T038, T045, T050 (honest startup messages) |
| User Experience and Accessibility | T053–T069 |
| Data durability | T016, T017, T027, T028, T102 |
| Workflow: merge gates, PR checklist, code review | T007, T008, T009, T108 |

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependency on an unfinished task)
- **[Story]**: The user story the task belongs to (US1–US4)
- Paths follow the layout in [plan.md, Project Structure](./plan.md#source-code-repository-root).
  `core/` below is short for `shared/src/commonMain/kotlin/app/metime/core/` and `coreTest/` for
  `shared/src/commonTest/kotlin/app/metime/core/`. All other paths are from the repository root.

---

## Phase 1: Setup (Shared Infrastructure)

**Purpose**: Create the three projects, tooling and CI so everything after this can build and
test on both platforms.

- [X] T001 Create the root Gradle build: `settings.gradle.kts` (modules `:shared`, `:androidApp`), `build.gradle.kts`, `gradle.properties` and the version catalog `gradle/libs.versions.toml` pinning every dependency in plan.md Technical Context to its latest stable version
- [X] T002 Configure the Kotlin Multiplatform module in `shared/build.gradle.kts`: targets `androidTarget`, `iosArm64`, `iosSimulatorArm64` and `jvm` (for fast tests); SQLDelight plugin with database `LibraryDatabase` in package `app.metime.db` and `verifyMigrations = true`; kotlinx.serialization; SKIE; an XCFramework named `MeTimeCore`
- [X] T003 Configure the Android app in `androidApp/build.gradle.kts` and `androidApp/src/main/AndroidManifest.xml`: minSdk 29, latest targetSdk, Compose BOM, Material 3 + `material3-adaptive-navigation-suite`, interim application ID `com.shohoud.metime` (to change before release, see plan.md Open Decisions), no `INTERNET` permission yet (T078 adds it with Sentry), and a `debug` source set
- [X] T004 Create the Xcode project `iosApp/MeTime.xcodeproj` with the `MeTime` app target (iOS/iPadOS 26, Swift 6 strict concurrency, iPhone + iPad), `MeTimeTests` and `MeTimeUITests` targets, interim bundle ID `com.shohoud.metime`, the App Group `group.com.shohoud.metime` in `iosApp/MeTime/MeTime.entitlements`, and a build phase that runs `./gradlew :shared:embedAndSignAppleFrameworkForXcode`
- [X] T005 [P] Configure Kotlin static analysis in `config/detekt/detekt.yml` and `.editorconfig` (ktlint), enabling `SwallowedException`, `TooGenericExceptionCaught` and `EmptyCatchBlock` as errors (Constitution XI)
- [X] T006 [P] Configure Swift static analysis in `.swiftlint.yml` and `.swift-format`, including a custom rule that flags empty `catch` blocks and `try?` on throwing calls whose result is discarded (Constitution XI)
- [X] T007 [P] Create CI workflow `.github/workflows/shared-android.yml` (Linux): `:shared:jvmTest`, `:androidApp:assembleDebug`, `:androidApp:lint`, `detekt`, `ktlintCheck`, Roborazzi verification, and Compose UI tests on an API 29 and a latest-API emulator. Also add `.github/dependabot.yml` with weekly update pull requests for Gradle, Swift packages and GitHub Actions, and security updates opened right away, so security releases can be applied within 14 days (Constitution X)
- [X] T008 [P] Create CI workflow `.github/workflows/ios.yml` (macOS): `:shared:iosSimulatorArm64Test`, `swiftlint --strict`, and `xcodebuild test` for `MeTime` on an iPhone and an iPad simulator
- [X] T009 [P] Write `CLAUDE.md` with the build, test and lint commands from quickstart.md, the module layout, and conventions (branch + PR to `main`, code-reviewer agent before pushing, `CLEANUP.md` for out-of-scope findings). Add `.github/pull_request_template.md` with the constitution's PR checklist (parameterized queries, endpoint authentication classification, secret handling, untrusted-input handling, migration safety, tests per Principles V and IX) and a link to the feature's spec and tasks
- [X] T010 [P] Create `CLEANUP.md` (empty list with format note) and `docs/architecture.md` (copy of the plan's Architecture section, to be kept current)
- [X] T011 [P] Update `.gitignore` for Gradle, Android Studio, Xcode (`DerivedData`, `xcuserdata`), `local.properties`, `*.xcconfig` secrets files and Claude local settings (`.claude/settings.local.json`)

**Checkpoint**: `./gradlew :shared:allTests :androidApp:assembleDebug` and the iOS build succeed
with empty sources, and both CI workflows are green.

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: The shared core every story depends on: platform adapters, the library database
(schema v1), safe opening and migration, settings, and `AppCore.start()`.

**⚠️ CRITICAL**: No user story work can begin until this phase is complete.

### Tests for the foundation (write first, must fail) ⚠️

- [X] T012 [P] Create test fakes in `coreTest/fakes/`: `FakeFileSystem.kt` (in-memory via Okio `FakeFileSystem`), `FakeClock.kt`, `FakeFreeSpace.kt`, `FakeAppInfo.kt`, `FakeImagePixels.kt`, `FakeDiagnosticsBridge.kt` (records calls, counts network attempts), and `TestPlatformServices.kt` combining them
- [X] T013 [P] Write schema tests in `coreTest/library/SchemaV1Test.kt` that open a fresh database and assert every table, column, default, check, foreign key (with cascade) and index in data-model.md: `content_item` (all columns, the `saved_at DESC`, `kind`, `source`, `state` indexes, partial unique indexes on `content_item.url` and `content_item.local_ref`), `note`, `playlist`, `playlist_entry` (primary key and unique `(playlist_id, position)`), `engagement_event` and `setting`; that `PRAGMA foreign_keys` is on; and that `user_version` is 1
- [X] T014 [P] Write validation tests in `coreTest/library/ValidationTest.kt` covering each rule in data-model.md for `content_item.url` (required unless `local_media`, absolute http/https only), `content_item.local_ref` (required for `local_media`), `content_item.title` (1–500 characters), `content_item.duration_seconds` and `content_item.progress_seconds` (bounds), `note.body` (1–20,000 characters), `playlist.name` (1–100 after trimming), `engagement_event.duration_seconds` (required for `time_spent`), and unknown enum values read from the database for `content_item.kind`, `content_item.state`, `content_item.availability`, `content_item.enrichment_status` and `engagement_event.type` being preserved rather than failing
- [X] T015 [P] Write settings tests in `coreTest/settings/SettingsRepositoryTest.kt`: defaults for every key in the data-model.md settings registry (`setting.key`) with both privacy settings off; enabling without `consentedAt` throws `IllegalArgumentException`; a write is persisted (`setting.value`, `setting.updated_at`) before `current` emits; values survive closing and reopening the database; unknown keys are kept
- [X] T016 [P] Write migration-safety tests in `coreTest/library/MigrationSafetyTest.kt`: before a migration a backup `backups/library-backup-v{N}.db` exists; a deliberately failing test migration rolls back, keeps the backup and returns `StartupState.MigrationFailed`; the backup is deleted only after the next successful launch (research.md R4)
- [X] T017 [P] Write automatic-recovery tests in `coreTest/library/LibraryRecoveryTest.kt` (research.md R4, FR-010): a database with a damaged page range is moved to `quarantine/library-{timestamp}.db` and never deleted or modified; `start()` repairs it into a new library and returns `LibraryRecovered` whose `RecoveryReport` counts match the rows that survived; rows failing domain validation and orphans (a `note.item_id`, `playlist_entry.item_id` or `engagement_event.item_id` whose parent wasn't recovered) are skipped and counted; a file with a destroyed header yields an empty library with `nothingRecovered = true`; `startupProgress` emits while repair runs and is null afterwards; only SQLite's corruption error is caught. Add `shared/src/jvmTest/kotlin/app/metime/core/library/RecoveryPerformanceTest.kt`: repairing a damaged 10,000-item library finishes within the CI time budget, and when a fake clock exhausts the 30-second budget, the rows copied so far are kept and `timedOut = true`
- [X] T018 [P] Write startup tests in `coreTest/StartupTest.kt`: a fresh install returns `Ready`; free space under 50 MB returns `ReadyLowStorage`; `start()` makes zero network attempts (via `FakeDiagnosticsBridge`); expected failures are returned as states, not thrown (contracts/shared-core-api.md, Startup)

### Implementation for the foundation

- [X] T019 Define `PlatformServices` and the adapter interfaces (`FileSystemAdapter`, `AppStorageLocations`, `Clock`, `FreeSpace`, `AppInfo`, `ImagePixelSource`, `DiagnosticsBridge`) in `core/platform/PlatformServices.kt`
- [X] T020 Write `shared/src/commonMain/sqldelight/app/metime/db/ContentItem.sq` creating `content_item` with every column, default, check and index from data-model.md (`content_item.id`, `content_item.kind`, `content_item.source`, `content_item.url`, `content_item.local_ref`, `content_item.title`, `content_item.thumbnail_url`, `content_item.duration_seconds`, `content_item.state`, `content_item.progress_seconds`, `content_item.availability`, `content_item.enrichment_status`, `content_item.metadata`, `content_item.saved_at`, `content_item.created_at`, `content_item.updated_at`), plus insert, select-by-id, list-by-`saved_at`, count and delete queries
- [X] T021 [P] Write `shared/src/commonMain/sqldelight/app/metime/db/Note.sq` creating `note` per data-model.md (`note.id`, `note.item_id` with cascade, `note.body`, `note.created_at`, `note.updated_at`, index `(item_id, created_at)`) with insert and list-by-item queries
- [X] T022 [P] Write `shared/src/commonMain/sqldelight/app/metime/db/Playlist.sq` creating `playlist` (`playlist.id`, `playlist.name`, `playlist.sort_index`, `playlist.created_at`, `playlist.updated_at`) and `playlist_entry` (`playlist_entry.playlist_id`, `playlist_entry.item_id`, `playlist_entry.position`, `playlist_entry.added_at`, with the keys and cascades in data-model.md), plus list queries ordered by `sort_index` and `position`
- [X] T023 [P] Write `shared/src/commonMain/sqldelight/app/metime/db/EngagementEvent.sq` creating `engagement_event` per data-model.md (`engagement_event.id`, `engagement_event.item_id` with cascade, `engagement_event.type`, `engagement_event.occurred_at`, `engagement_event.duration_seconds`, `engagement_event.is_estimated`, `engagement_event.created_at`, both indexes) with insert and list queries
- [X] T024 [P] Write `shared/src/commonMain/sqldelight/app/metime/db/Setting.sq` creating `setting` (`setting.key`, `setting.value`, `setting.updated_at`) with get, upsert, list-all and delete-all queries
- [X] T025 Implement the domain model and validators in `core/library/model/` (`ContentItem.kt`, `Note.kt`, `Playlist.kt`, `EngagementEvent.kt`, `Enums.kt`, `Validation.kt`) enforcing the rules cited in T014. Each enum has an `Unknown(raw: String)` case so values from newer versions survive. IDs are UUID v4 lowercase strings and timestamps are UTC epoch milliseconds (data-model.md Conventions)
- [X] T026 Implement `core/library/LibraryDatabase.kt`: create the SQLDelight driver at `AppStorageLocations.libraryDb`, enable WAL and `foreign_keys`, run `PRAGMA quick_check`, and expose the typed queries
- [X] T027 Implement `core/library/LibraryMigrator.kt`: read `user_version`, take an online backup to `backups/` before migrating, run pending migrations in one transaction, roll back on failure, and delete backups after the next successful launch (research.md R4)
- [X] T028 Implement automatic recovery (research.md R4): `core/library/QuarantineManager.kt` moves an unreadable database (and its `-wal`/`-shm`) to `quarantine/library-{timestamp}.db`, never deleting it; `core/library/TolerantReader.kt` reads a damaged database read-only by `rowid` ranges, splitting failing ranges to skip single bad rows; `core/library/LibraryRepairer.kt` copies tables in dependency order into a new library through the domain validators from T025, builds the `RecoveryReport`, emits `AppCore.startupProgress`, and enforces the 30-second budget. Wire it into `start()` (T030)
- [X] T029 Implement the settings registry and `SettingsRepository` in `core/settings/SettingsRegistry.kt` and `core/settings/SettingsRepository.kt` with typed keys `privacy.crash_reports`, `privacy.usage_diagnostics` and `nav.last_area` (data-model.md settings registry, `setting.key`, `setting.value`) and a `StateFlow<Settings>`
- [X] T030 Implement `core/AppCore.kt` and `core/StartupState.kt`: the composition root from contracts/shared-core-api.md (including `RecoveryReport`, `TableCounts` and `StartupProgress`), and `start()` running open → integrity check (repair via T028 on failure) → migrate → free-space check, with a `startupSteps` hook so US4 can insert the pending-erase step at the front
- [X] T031 [P] Implement Android adapters in `shared/src/androidMain/kotlin/app/metime/core/platform/AndroidPlatformServices.kt` (app-private files dir, `StatFs` free space, package version, system clock)
- [X] T032 [P] Implement iOS adapters in `shared/src/iosMain/kotlin/app/metime/core/platform/IosPlatformServices.kt` (App Group container via `NSFileManager.containerURLForSecurityApplicationGroupIdentifier`, volume free space, bundle version)
- [X] T033 [P] Configure on-device logging in `core/logging/Log.kt` (Kermit, no network sink) with a documented rule that log messages never include titles, URLs, paths, notes or account IDs (Constitution X)
- [X] T034 Create the test-only generator `coreTest/fixtures/FixtureGenerator.kt` and its outputs: the schema-v1 fixture `shared/src/commonTest/resources/fixtures/library-v1.db` (every table populated) and the 10,000-item sample library `shared/src/commonTest/resources/fixtures/sample-library-10k.db`. No sample-data code lives in `commonMain`, so nothing ships in release builds (Constitution X). Debug builds get the sample database as a bundled file (T051, T052)

**Checkpoint**: `./gradlew :shared:allTests` passes on JVM and the iOS simulator. The core can be
started from both apps.

**Implementation notes (Phase 2)**: the schema version lives in `library_meta` rather than
`user_version` (data-model.md Conventions); tests use real temporary directories instead of
Okio's `FakeFileSystem`, because SQLite needs real files; the connection class lives in
`core/library/LibraryConnection.kt`; the 10,000-item sample library is generated on demand by
`./gradlew :shared:generateSampleLibrary` (10 MB, not committed), while the small schema-v1
fixture is committed.

---

## Phase 3: User Story 1 – Open the app and find my way around (Priority: P1) 🎯 MVP

**Goal**: The app opens offline with no account straight to the Library, and the user can move
between Library, Playlists, Insights and Settings, each with an empty state. The last area is
restored within 24 hours.

**Independent Test**: Fresh install on an iOS and an Android device in airplane mode. Open, visit
all four areas, force-quit and reopen (quickstart.md scenarios 1–2).

### Tests for User Story 1 (write first, must fail) ⚠️

- [X] T035 [P] [US1] Write `coreTest/navigation/NavigationStateStoreTest.kt`: no saved area → `LIBRARY`; left 23 h 59 min ago → that area; left 24 h or more ago → `LIBRARY`; `recordArea` and `recordBackgrounded` both persist `nav.last_area` with the current time, so an area chosen two days ago but left an hour ago is restored (data-model.md settings registry, `setting.key`, `setting.value`)
- [X] T036 [P] [US1] Write Android UI tests in `androidApp/src/androidTest/kotlin/app/metime/android/shell/ShellNavigationTest.kt`: first launch shows the Library with no dialog; each of the four areas opens in one tap from any other; restart restores the last area; with the debug clock moved forward 25 h the Library opens
- [X] T037 [P] [US1] Write iOS UI tests in `iosApp/MeTimeUITests/ShellNavigationUITests.swift` covering the same cases as T036, using launch arguments for a clean install and the debug clock override
- [X] T038 [P] [US1] Write Android UI tests in `androidApp/src/androidTest/kotlin/app/metime/android/shell/StartupMessagesTest.kt` for each `StartupState`, driven by the debug "simulate startup state" switch: the low-storage banner is non-blocking; the migration-failed message shows the right text and actions; the repair progress screen appears while `startupProgress` is non-null; the library-recovered message shows recovered and skipped counts and "Export what can be read", and the fresh-start wording when `nothingRecovered`
- [X] T039 [P] [US1] Write iOS UI tests in `iosApp/MeTimeUITests/StartupMessagesUITests.swift` covering the same cases as T038

### Implementation for User Story 1

- [X] T040 [US1] Implement `Area` and `NavigationStateStore` (`initialArea`, `recordArea`, `recordBackgrounded`) in `core/navigation/NavigationStateStore.kt` and expose it on `AppCore` (contracts/shared-core-api.md, Navigation)
- [X] T041 [P] [US1] Implement Android startup in `androidApp/src/main/kotlin/app/metime/android/MeTimeApplication.kt` and `MainActivity.kt`: create `AppCore`, call `start()` off the main thread, show a splash-to-content transition, then the shell
- [X] T042 [US1] Implement the Android shell in `androidApp/src/main/kotlin/app/metime/android/shell/MeTimeShell.kt` with `NavigationSuiteScaffold` (bar / rail / drawer by window size), initial area from `NavigationStateStore`, `recordArea` on each change, and `recordBackgrounded` when the process lifecycle reaches `ON_STOP`
- [X] T043 [P] [US1] Implement Android empty states in `androidApp/src/main/kotlin/app/metime/android/library/LibraryEmptyState.kt`, `playlists/PlaylistsEmptyState.kt` and `insights/InsightsEmptyState.kt` with headline, explanation and next step (FR-005). Strings in `androidApp/src/main/res/values/strings.xml`
- [X] T044 [P] [US1] Implement the Android Settings area root in `androidApp/src/main/kotlin/app/metime/android/settings/SettingsScreen.kt` as a titled, empty list that US3 fills in
- [X] T045 [US1] Implement Android startup messages in `androidApp/src/main/kotlin/app/metime/android/shell/StartupMessages.kt`: low-storage banner, repair progress screen bound to `AppCore.startupProgress`, migration-failed screen, and the library-recovered message with counts from the `RecoveryReport` (and fresh-start wording when nothing was recovered) shown over the recovered library. Export buttons are wired in US4 (T100)
- [X] T046 [P] [US1] Implement iOS startup in `iosApp/MeTime/MeTimeApp.swift` and `iosApp/MeTime/Shell/AppModel.swift`: create `AppCore` with the Swift-side adapters, `await start()`, publish `StartupState` to SwiftUI
- [X] T047 [US1] Implement the iOS shell in `iosApp/MeTime/Shell/ShellView.swift` with `TabView` using `.sidebarAdaptable` (tab bar on iPhone, sidebar on iPad), initial area from `NavigationStateStore`, `recordArea` on change, and `recordBackgrounded` when `scenePhase` becomes `.background`
- [X] T048 [P] [US1] Implement iOS empty states in `iosApp/MeTime/Library/LibraryEmptyState.swift`, `iosApp/MeTime/Playlists/PlaylistsEmptyState.swift` and `iosApp/MeTime/Insights/InsightsEmptyState.swift`, with strings in `iosApp/MeTime/Resources/Localizable.xcstrings`
- [X] T049 [P] [US1] Implement the iOS Settings area root in `iosApp/MeTime/Settings/SettingsView.swift` as a titled, empty `Form` that US3 fills in
- [X] T050 [US1] Implement iOS startup messages in `iosApp/MeTime/Shell/StartupMessages.swift` (same states and progress screen as T045)
- [X] T051 [P] [US1] Implement the Android debug menu in `androidApp/src/debug/kotlin/app/metime/android/debug/DebugMenu.kt` (clock override, simulate startup state, load sample library (copies `sample-library-10k.db` from `androidApp/src/debug/assets/`, filled from the T034 fixture by a Gradle copy task), corrupt library (damage a page range), destroy library (overwrite the header), simulate migration failure, stop erase halfway), excluded from release by the source set
- [X] T052 [P] [US1] Implement the iOS debug menu and launch-argument handling in `iosApp/MeTime/Debug/DebugMenu.swift`, wrapped in `#if DEBUG`, with the same switches as T051. The sample database is copied into the app bundle by a build phase that runs only for the Debug configuration

**Checkpoint**: US1 tests (T035–T039) pass on both platforms. The app is a working, navigable
shell: the MVP.

**Implementation notes (US1)**: debug overrides reach the app through a `BuildVariantHooks` object
with separate debug and release source sets on Android, and `#if DEBUG` `DebugOverrides` on iOS, so
release builds carry no test controls. Both debug menus can move the clock, simulate every startup
state, load the sample library, and damage or destroy the library. Android can also force the real
migration-failure path with a failing schema. iOS simulates that state instead: a Kotlin exception
can't be thrown from a Swift `LibrarySchema`, and the real path is covered by `MigrationSafetyTest`
on the iOS simulator. "Stop erase halfway" is added with Erase in US4 (T097). The iOS project is
generated from `iosApp/project.yml` with XcodeGen. Startup actions such as "Export what can be read"
are added by US4 (T100).

---

## Phase 4: User Story 2 – The app feels native and looks striking, in light or dark (Priority: P1)

**Goal**: A bold, content-driven visual identity on top of Liquid Glass and Material 3
Expressive, with guaranteed contrast, designed empty states, adaptive tablet layouts and full
accessibility (dark mode, large text, screen readers, reduce motion and transparency, RTL).

**Independent Test**: Switch theme, text size, screen reader, reduce motion and transparency, and
RTL on each platform and walk every screen. Rotate a tablet. Run the design review
(quickstart.md scenarios 3–4).

### Tests for User Story 2 (write first, must fail) ⚠️

- [X] T053 [P] [US2] Write `coreTest/color/ContentColorEngineTest.kt`: for a corpus of sample images in `shared/src/commonTest/resources/images/` and 1,000 random seeds, every `x`/`onX` pair in both light and dark palettes has a contrast ratio of at least 4.5:1; `brand` is derived from `brandSeed` (#515EE7) and passes the same checks: the seed itself as light-theme `primary` (5.12:1 with white), and a lighter tone as dark-theme `primary` (the seed is only 4.10:1 on black); the same input always produces the same palettes (FR-015b)
- [X] T054 [P] [US2] Write Android screenshot tests in `androidApp/src/test/kotlin/app/metime/android/screenshots/ShellScreenshotTest.kt` (Roborazzi) for every screen in light, dark, font scale 2.0, RTL, phone and tablet widths, with recorded baselines under `androidApp/src/test/screenshots/`
- [X] T055 [P] [US2] Write Android accessibility tests in `androidApp/src/androidTest/kotlin/app/metime/android/a11y/AccessibilityTest.kt` with Compose accessibility checks enabled on every screen, asserting content descriptions on every control and that decorative animations are disabled when the animator scale is 0
- [X] T056 [P] [US2] Write Android adaptive-layout tests in `androidApp/src/androidTest/kotlin/app/metime/android/shell/AdaptiveLayoutTest.kt`: navigation bar at compact width, rail at medium, drawer or rail at expanded, in both orientations
- [X] T057 [P] [US2] Write iOS snapshot tests in `iosApp/MeTimeTests/SnapshotTests.swift` (swift-snapshot-testing) for every screen in light, dark, the largest accessibility text size, RTL, iPhone and iPad
- [X] T058 [P] [US2] Write iOS accessibility audits in `iosApp/MeTimeUITests/AccessibilityAuditUITests.swift` calling `performAccessibilityAudit()` on every screen, plus runs with Reduce Motion and Reduce Transparency on, asserting no decorative animation and opaque backgrounds
- [X] T059 [P] [US2] Write iPad layout tests in `iosApp/MeTimeUITests/AdaptiveLayoutUITests.swift`: sidebar shown on iPad in both orientations and tab bar on iPhone

### Implementation for User Story 2

- [X] T060 [US2] Create `design/tokens.json` (type scale, spacing, corner radii, motion durations, `brandSeed` = `#515EE7`, RGB 81, 94, 231, research.md R9) and the generator (the root Gradle task `generateTokens`; no Kotlin script runner is needed) that writes `androidApp/src/main/kotlin/app/metime/android/theme/Tokens.kt` and `iosApp/MeTime/Theme/Tokens.swift`, run from both builds
- [X] T061 [US2] Implement `ContentColorEngine` in `core/color/ContentColorEngine.kt` and `core/color/Contrast.kt` using a Material Color Utilities port (quantize → score → HCT tonal palettes), shifting tones until every pair meets 4.5:1, and expose it on `AppCore` (research.md R9, contracts/shared-core-api.md, Content color)
- [X] T062 [P] [US2] Implement the Android theme in `androidApp/src/main/kotlin/app/metime/android/theme/MeTimeTheme.kt`, `Typography.kt` and `Motion.kt`: map `ContentPalettes` onto a Material 3 `ColorScheme`, follow `isSystemInDarkTheme()`, apply the Expressive motion scheme, and fall back to no or fade motion when animations are off
- [X] T063 [P] [US2] Implement the iOS theme in `iosApp/MeTime/Theme/Theme.swift`, `Typography.swift` and `Motion.swift`: map palettes to SwiftUI colors and tints without overriding system materials, use Dynamic Type text styles, and read `accessibilityReduceMotion` and `accessibilityReduceTransparency` from the environment
- [X] T064 [P] [US2] Add empty-state illustrations: SVG sources in `design/illustrations/` (`library.svg`, `playlists.svg`, `insights.svg`), converted to `androidApp/src/main/res/drawable/` vectors and `iosApp/MeTime/Resources/Assets.xcassets` vectors, tintable from the active palette
- [X] T065 [US2] Restyle the Android empty states and shell (`androidApp/src/main/kotlin/app/metime/android/library/LibraryEmptyState.kt`, `playlists/PlaylistsEmptyState.kt`, `insights/InsightsEmptyState.kt`, `shell/MeTimeShell.kt`, from T042–T043) per the spec's Design Direction: illustration, large expressive headline, next step, palette-tinted background, meaningful entrance motion gated on reduced motion (FR-015a, FR-015d)
- [X] T066 [US2] Restyle the iOS empty states and shell (`iosApp/MeTime/Library/LibraryEmptyState.swift`, `Playlists/PlaylistsEmptyState.swift`, `Insights/InsightsEmptyState.swift`, `Shell/ShellView.swift`, from T047–T048) the same way, keeping Liquid Glass tab bar and sidebar materials (FR-015a, FR-015d)
- [X] T067 [P] [US2] Make every Android screen pass at font scale 2.0 and in RTL (scrolling containers, no fixed heights, mirrored icons) in the files under `androidApp/src/main/kotlin/app/metime/android/`
- [X] T068 [P] [US2] Make every iOS screen pass at the largest accessibility text size and in RTL (`ViewThatFits`, no fixed frames, mirrored symbols) in the files under `iosApp/MeTime/`
- [X] T069 [US2] Create `docs/design-reviews.md` with the review templates for SC-009 and SC-010 (reference apps from the spec's Design Direction, reviewers, verdict per screen, words used by test users) and for the SC-003 first-time-user test (participants, time to find each area, pass if 90% find every area within 10 seconds; quickstart.md scenario 4a)

**Checkpoint**: US2 tests (T053–T059) pass, and recorded screenshots and snapshots are approved
in review.

---

## Phase 5: User Story 3 – Adjust how MeTime works in Settings (Priority: P2)

**Goal**: Settings with Privacy (opt-in crash reports and usage diagnostics with disclosures),
Storage, Your data (entry points only, wired in US4) and About. Every change is immediate,
persistent and offline, and nothing is sent by default.

**Independent Test**: Change each setting, force-quit, reopen offline and confirm values. Run the
no-network walkthrough (quickstart.md scenario 5).

### Tests for User Story 3 (write first, must fail) ⚠️

- [X] T070 [P] [US3] Write `coreTest/diagnostics/DiagnosticsControllerTest.kt`: with both settings off the bridge is never initialized; enabling crash reports starts crash capture only; enabling usage diagnostics starts handled-error and performance capture; disabling stops capture immediately and purges queued events; the install ID is created on first opt-in and deleted when both are off (data-model.md files table, `diagnostics/install-id`)
- [X] T071 [P] [US3] Write `coreTest/diagnostics/DiagnosticsScrubberTest.kt`: events seeded with item titles, URLs, local file names and paths, note text, email addresses and account IDs come out with all of them removed, while device model, OS version and app version are kept (FR-025)
- [X] T072 [P] [US3] Write `coreTest/storage/StorageUsageServiceTest.kt`: totals include the database with `-wal`/`-shm`, backups, quarantine and cache; running totals are emitted before the final one; files outside app storage are never counted
- [X] T073 [P] [US3] Write Android UI tests in `androidApp/src/androidTest/kotlin/app/metime/android/settings/SettingsTest.kt`: both privacy switches off on a fresh install; turning one on shows the disclosure naming Sentry, cancel leaves it off and confirm turns it on; the value survives an app restart; Storage shows a total; About shows version, privacy policy, licenses and support; no entries for unreleased features exist
- [X] T074 [P] [US3] Write iOS UI tests in `iosApp/MeTimeUITests/SettingsUITests.swift` covering the same cases as T073
- [X] T075 [P] [US3] Write Android no-network test in `androidApp/src/androidTest/kotlin/app/metime/android/privacy/NoNetworkTrafficTest.kt`: walk every screen with default settings and assert the app's UID transmitted zero bytes (`TrafficStats.getUidTxBytes`) and the diagnostics SDK was not initialized (SC-008)
- [X] T076 [P] [US3] Write iOS no-network test in `iosApp/MeTimeUITests/NoNetworkUITests.swift`: launch with a debug-only `URLProtocol` that records every request, walk every screen with default settings, assert none were recorded and the diagnostics SDK reports not started (SC-008)

### Implementation for User Story 3

- [X] T077 [US3] Implement `DiagnosticsController` and the event scrubber in `core/diagnostics/DiagnosticsController.kt` and `core/diagnostics/Scrubber.kt`, subscribed to `SettingsRepository.current`, with the install ID in `diagnostics/install-id` (research.md R11)
- [X] T078 [P] [US3] Add the `INTERNET` permission to `androidApp/src/main/AndroidManifest.xml` and implement the Sentry bridges in `androidApp/src/main/kotlin/app/metime/android/diagnostics/SentryBridge.kt` and `iosApp/MeTime/Diagnostics/SentryBridge.swift` (in the apps, so the shared core never links an SDK; Sentry's auto-start is removed from the Android manifest): initialize only on `start`, disable default PII, IP collection and user IDs, set `beforeSend` to the scrubber, and close and clear the outbox on `stop`. Read the DSN from `BuildConfig` (Android) and an `.xcconfig`-backed `Info.plist` key (iOS), injected from CI secrets and never committed (Constitution X)
- [X] T079 [US3] Implement `StorageUsageService` in `core/storage/StorageUsageService.kt` and expose it on `AppCore` (research.md R12)
- [X] T080 [P] [US3] Implement the Android Privacy section and disclosure in `androidApp/src/main/kotlin/app/metime/android/settings/PrivacySection.kt` and `PrivacyDisclosureSheet.kt` (what is sent, to whom, why; confirm and cancel; passes the confirmation time as `consentedAt`)
- [X] T081 [P] [US3] Implement the Android Storage, Your data (entry rows only) and About sections in `androidApp/src/main/kotlin/app/metime/android/settings/StorageSection.kt`, `YourDataSection.kt` and `AboutScreen.kt`, with the open-source license list generated at build time (AboutLibraries) and the privacy policy and support links from `design/tokens.json` config placeholders
- [X] T082 [US3] Assemble the Android Settings screen in `androidApp/src/main/kotlin/app/metime/android/settings/SettingsScreen.kt` (extends T044) with the four sections in FR-016 order
- [X] T083 [P] [US3] Implement the iOS Privacy section and disclosure in `iosApp/MeTime/Settings/PrivacySection.swift` and `PrivacyDisclosureSheet.swift` (same behavior as T080)
- [X] T084 [P] [US3] Implement the iOS Storage, Your data (entry rows only) and About sections in `iosApp/MeTime/Settings/StorageSection.swift`, `YourDataSection.swift` and `AboutView.swift`, with licenses generated at build time (`scripts/ios-licenses.py`: the core's libraries from the AboutLibraries export plus the vendored Sentry licence; LicensePlist covers only Swift packages) and the same links as T081
- [X] T085 [US3] Assemble the iOS Settings screen in `iosApp/MeTime/Settings/SettingsView.swift` (extends T049) with the four sections in FR-016 order
- [X] T086 [US3] Add the iOS privacy manifest `iosApp/MeTime/PrivacyInfo.xcprivacy` and the store declarations in `docs/store-privacy.md`. Both stores require optional, opt-in collection to be declared: declare crash data and performance data (and diagnostic error data) as collected, optional, not linked to the user's identity and not used for tracking. Declare the required-reason APIs the app uses (for example file timestamps and disk space), and include the Sentry SDK's own privacy manifest. Map the same answers onto Apple's App Privacy labels and Google Play's Data safety form, and state that nothing is shared with third parties for advertising

**Checkpoint**: US3 tests (T070–T076) pass on both platforms, and the no-network tests are green.

**Implementation notes (US3)**: the Sentry bridges live in the apps, not the core, so the shared
core never links an SDK. On iOS the Sentry xcframework is fetched and checksum-verified by
`scripts/fetch-sentry.sh` because Swift Package Manager's binary download stalled. Privacy
disclosures are presented from the Form itself (sheets inside Form sections don't present). Test
files for T073–T076 were written alongside the screens rather than strictly before them.

---

## Phase 6: User Story 4 – Own my data: export and erase (Priority: P3)

**Goal**: Export the whole library to one schema-valid JSON file through the share/save sheet,
salvage-export after a failed migration or a damaged library, and erase all app data with a
two-step confirmation and resumable deletion.

**Independent Test**: Load the sample library, export and validate the file, interrupt an export,
erase and inspect storage, interrupt an erase (quickstart.md scenarios 6–8).

### Tests for User Story 4 (write first, must fail) ⚠️

- [X] T087 [P] [US4] Write the export contract test in `shared/src/jvmTest/kotlin/app/metime/core/export/ExportSchemaContractTest.kt`: exports of the empty library, the schema-v1 fixture and the 10,000-item sample library all validate against `specs/001-app-core-settings/contracts/library-export.schema.json` (JSON Schema 2020-12 validator); counts of items, notes, playlists, events and settings match the database; playlist `itemIds` follow `playlist_entry.position`; unknown setting keys are kept; `local_media` items carry no `local_ref` value, file name or path anywhere in the file
- [X] T088 [P] [US4] Write `coreTest/export/ExportAtomicityTest.kt`: cancelling mid-way leaves no final file and deletes the temporary one; a leftover `cache/exports/*.tmp` is removed by the next `start()`; `Completed` is emitted only after the rename; not enough space returns `Failed(NOT_ENOUGH_SPACE)`
- [X] T089 [P] [US4] Write `shared/src/jvmTest/kotlin/app/metime/core/export/ExportPerformanceTest.kt`: a 10,000-item export finishes within a CI time budget and peak heap growth stays below a fixed bound (streaming, SC-006)
- [X] T090 [P] [US4] Write `coreTest/export/SalvageExportTest.kt`: after `MigrationFailed` (from the backup) and after `LibraryRecovered` (from the quarantined copy, using the `TolerantReader` from T028), `salvageExport()` produces a schema-valid file with `"salvage": true` containing every row that can be read (including rows that automatic recovery skipped for failing validation, written as-is where the schema allows), and never modifies the source file
- [X] T091 [P] [US4] Write `coreTest/erase/EraseServiceTest.kt`: erase deletes the database with `-wal`/`-shm`, backups, quarantine, cache, downloads, temporary exports, settings and the diagnostics install ID; it deletes nothing outside app storage (a file planted in a fake "user folder" survives); with the marker present, `start()` finishes the erase before opening the library; afterwards `start()` returns `Ready` with defaults (FR-023, SC-007)
- [X] T092 [P] [US4] Write Android UI tests in `androidApp/src/androidTest/kotlin/app/metime/android/settings/YourDataTest.kt`: export shows progress and fires a share intent with a `content://` file (Espresso-Intents); erase needs two deliberate steps, its text lists what is deleted and says user folders aren't touched; after erasing, the app is in its first-launch state
- [X] T093 [P] [US4] Write iOS UI tests in `iosApp/MeTimeUITests/YourDataUITests.swift` covering the same cases as T092 (share sheet presented, two-step erase, first-launch state afterwards)

### Implementation for User Story 4

- [X] T094 [US4] Implement the export model in `core/export/ExportModel.kt` (kotlinx.serialization DTOs matching contracts/library-export.schema.json) mapping each field from data-model.md: `content_item.*` → `items[]` (with `content_item.local_ref` deliberately never exported, per FR-020 and Constitution III, `content_item.metadata` as a JSON object and nested `note.*` as `notes[]`), `playlist.*` with `playlist_entry.position` order → `itemIds`, `engagement_event.*` → `engagementEvents[]` (`engagement_event.is_estimated` → `isEstimated`), `setting.key`/`setting.value` → `settings`, and epoch milliseconds → ISO 8601 UTC
- [X] T095 [US4] Implement the streaming writer in `core/export/ExportWriter.kt` (Okio sink, page-by-page queries, write to `cache/exports/*.tmp`, flush, atomic rename to `MeTime-Export-YYYY-MM-DD.json`) (research.md R7)
- [X] T096 [US4] Implement `ExportService` with `export()` and `salvageExport()` in `core/export/ExportService.kt`, plus the startup step that removes leftover temporary exports, registered through `AppCore.startupSteps` (contracts/shared-core-api.md, Export)
- [X] T097 [US4] Implement `EraseService` in `core/erase/EraseService.kt` (write `erase-pending` marker, close the database, delete only under `AppStorageLocations`, clear settings, delete marker last) and register the resume-erase step first in `AppCore.startupSteps` (research.md R8)
- [X] T098 [P] [US4] Implement Android export and erase UI in `androidApp/src/main/kotlin/app/metime/android/settings/ExportFlow.kt` (progress, `FileProvider` share intent declared in `AndroidManifest.xml` and `res/xml/file_paths.xml`) and `EraseConfirmation.kt` (two-step dialog), wired into `YourDataSection.kt`
- [X] T099 [P] [US4] Implement iOS export and erase UI in `iosApp/MeTime/Settings/ExportFlow.swift` (progress, share sheet with the exported file URL) and `EraseConfirmation.swift` (two-step `confirmationDialog`), wired into `YourDataSection.swift`
- [X] T100 [US4] Wire the "Export what can be read" actions on the migration-failed and library-recovered screens to `salvageExport()` in `androidApp/src/main/kotlin/app/metime/android/shell/StartupMessages.kt` and `iosApp/MeTime/Shell/StartupMessages.swift`
- [X] T101 [P] [US4] Write `docs/export-format.md`: a human-readable description of every field in contracts/library-export.schema.json, versioning rules (readers ignore unknown fields; `formatVersion` changes only on breaking changes) and an example file

**Checkpoint**: US4 tests (T087–T093) pass on both platforms. All four stories work
independently.

---

## Phase 7: Polish & Cross-Cutting Concerns

**Purpose**: Performance, upgrade safety, release hardening and final validation across all
stories.

- [X] T102 [P] Write `coreTest/library/MigrationFixturesTest.kt`, which iterates every fixture in `shared/src/commonTest/resources/fixtures/` (only v1 for now), migrates it to the current version, and asserts every row and value survives, including a 10,000-item fixture (SC-005). Document in `CLAUDE.md` that each release with a schema change MUST add a fixture
- [X] T103 [P] Add the Android startup benchmark and baseline profile in `androidApp/benchmark/src/main/kotlin/app/metime/benchmark/StartupBenchmark.kt` (cold and warm start with the 10,000-item sample library, target ≤ 2 s / ≤ 1 s, SC-001)
- [X] T104 [P] Add the iOS launch performance test in `iosApp/MeTimeUITests/LaunchPerformanceTests.swift` using `XCTApplicationLaunchMetric` with the sample library (SC-001)
- [X] T105 [P] Add a release-hardening CI step in `.github/workflows/shared-android.yml` and `.github/workflows/ios.yml` that builds release variants and fails if debug-menu classes or symbols, clock overrides, the test `URLProtocol` or the `sample-library-10k.db` fixture are present, and checks that no Sentry DSN or other secret is committed (Constitution X)
- [X] T106 Update `docs/architecture.md` and `CLAUDE.md` to match what was built (modules, startup flow, adding a setting, adding a migration and fixture)
- [ ] T107 Run every scenario in `specs/001-app-core-settings/quickstart.md` on a phone and a tablet on both platforms and record results, including the design review (SC-009, SC-010) and the first-time-user test (SC-003) in `docs/design-reviews.md`
- [ ] T108 Review all changes with the code-reviewer agent, fix every medium or higher finding, repeat until none are left, and record out-of-scope findings in `CLEANUP.md`

---

## Phase 8: Code review fixes (five-axis review, 2026-11-28)

**Purpose**: Fix every medium-or-higher finding from the five-axis review of T001–T052 (Android,
shared core and iOS reviewers plus a cross-codebase invariants pass), and apply the
phone-upgrade backup decision (FR-027, FR-028). Each fix starts with a test that fails today.
Low findings are tracked in `CLEANUP.md`. Order: data safety, crashes, threading, behavior,
accessibility and parity, tests and tooling.

### Data safety (core)

- [X] T109 Make repair resumable: write a `repair-pending` marker naming the quarantined file, repair into a staging database in `cache/work/`, move it into place atomically and delete the marker last; `start()` resumes a pending repair; close the connection on failure. Test: an injected failure mid-repair, then a second `start()` returns `LibraryRecovered` with all rows (`core/library/LibraryOpener.kt`, `LibraryRepairer.kt`, `coreTest/library/LibraryRecoveryTest.kt`)
- [X] T110 In `TolerantReader`, find a table's upper bound when `max(rowid)` fails (probe guarded ranges past the last readable rowid); report an unreadable table, or one missing from a damaged schema, as unknown rather than zero; read rowids ≤ 0. Test: damage the page holding a table's last rows; assert most rows are recovered (`core/library/TolerantReader.kt`)
- [X] T111 Handle low storage during an upgrade: check free space before the backup, catch the I/O error, delete any partial backup and return `MigrationFailed` with the library untouched; same handling for repair's working copy. Test: a file system whose copy fails (`core/library/LibraryMigrator.kt`, `LibraryRepairer.kt`, `coreTest/library/MigrationSafetyTest.kt`)
- [X] T112 Before repairing, read the damaged library's schema version; if it is newer than the app, quarantine it and return `MigrationFailed` instead of repairing down. Test with `TestSchemaV2` plus damage (`core/library/LibraryOpener.kt`)
- [X] T113 Make `Validation` at least as strict as the schema's CHECK constraints (reject `\u0000` in `content_item.title`, `note.body`, `playlist.name`; `content_item.metadata` must be a JSON object, data-model.md); in repair, insert row by row and count a constraint failure as a skipped row (`core/library/model/Validation.kt`, `LibraryRepairer.kt`, tests)
- [X] T114 Run migrations with foreign keys off (set before the transaction), check `PRAGMA foreign_key_check` inside it and roll back on violations, turn them back on in `finally`. Test: a v2 migration that rebuilds `content_item` keeps every note, event and entry (`core/library/LibraryMigrator.kt`)
- [X] T115 Make repair read the columns the damaged file actually has (intersect with `PRAGMA table_info`, default the missing ones). Test: a source without `enrichment_status` (`core/library/LibraryRepairer.kt`)
- [X] T116 Protect the upgrade fixtures: the fixture task writes `library-v{version}.db` and refuses to overwrite; commit the SQLDelight schema baseline (`databases/1.db`); CI runs `:shared:verifySqlDelightMigration` (`shared/build.gradle.kts`, `FixtureGenerator.kt`, `.github/workflows/shared-android.yml`)
- [X] T117 When the repair budget runs out, count unread rows of the current and remaining tables as skipped (research.md R4.6); extend `budgetExhaustionKeepsRowsCopiedSoFar` to assert totals (`core/library/TolerantReader.kt`, `LibraryRepairer.kt`)

**Group notes (T109–T117)**: migrations run on a connection opened with foreign keys off
(`DatabaseDriverFactory.open(db, foreignKeys = false)`), because drivers may switch connections
and SQLite ignores the setting inside a transaction. The reader uses only full (non-partial)
indexes to find bounds and real lost rows. The Android migration path is verified by the shared
tests' logic and the debug "Simulate migration failure" switch; no Android instrumented
migration test exists yet.

### Crashes instead of honest messages

- [X] T118 Add `@Throws(Exception::class)` to every core function the apps call (`AppCore.start`, `libraryCounts`, `NavigationStateStore`, `SettingsRepository` setters), so Swift receives errors; iOS test that a failing core reaches `.unexpectedError` (`shared/src/commonMain/...`, `iosApp/MeTimeTests/`)
- [X] T119 Android "couldn't start" screen: `AppSession` turns an unexpected startup failure into an `UnexpectedError` state (narrow catch with justification), `MeTimeRoot` shows `UnexpectedErrorScreen` with the iOS wording, the splash condition releases on it, plus a simulation and UI test on both platforms (`androidApp/.../shell/`, `iosApp/MeTimeUITests/`)
- [X] T120 Library writes from the shells never crash the app: `AppSession.launch` (Android) handles named storage errors, logging the type only; later save features surface them (FR-026). Test with a driver whose write fails (`androidApp/.../shell/AppSession.kt`)
- [X] T121 iOS startup survives cancellation: `AppModel` owns a single start task not tied to a view, `CancellationError` isn't mapped to `.unexpectedError`, and core `start()` completes and caches its state even if the caller is cancelled; also cancel the previous progress task and guard late progress updates (`iosApp/MeTime/Shell/AppModel.swift`, `core/AppCore.kt`)

**Group notes (T118–T121)**: "couldn't start" is simulated for real on both platforms (debug
drivers that fail to open), so the UI tests exercise the actual failure path; on iOS this also
proves `@Throws` carries Kotlin errors to Swift. The iOS failing driver lives in `iosMain`
(`SimulatedFailureDriverFactory`) because Swift can't throw Kotlin exceptions; release builds
never construct it. The shared core now exposes Okio and the SQLDelight runtime as `api`
dependencies, since its public interfaces use their types.

### Threading and lifecycle

- [X] T122 Make `restartCore` non-blocking and safe: close and `whileClosed` run off the main thread after in-flight work finishes, a new session is always installed in `finally`, and errors go back to the caller (both platforms; Erase in US4 depends on this) (`MeTimeApplication.kt`, `AppSession.kt`, `AppModel.swift`)
- [X] T123 Give `AppCore` one core-owned, single-threaded dispatcher used by `start`, settings, navigation and `libraryCounts`; make the settings setters `suspend` as the contract says; `AppSession.close` cancels and waits for its jobs before closing the core (`core/AppCore.kt`, `settings/`, `navigation/`, `AppSession.kt`, contract)

### Behavior and privacy

- [X] T124 Fix FR-006 at the source: the shells record the area actually on screen when the app is backgrounded (`recordBackgrounded(current)`), and re-check the 24-hour rule when a running app returns to the foreground; Android doesn't restore a stale area from saved state. Core and UI tests on both platforms (`navigation/NavigationStateStore.kt`, `MeTimeShell.kt`, `ShellView.swift`)
- [X] T125 Consent fails closed: `enabled` counts only with a `consented_at`; unreadable values count as off; repair validates the privacy keys. Tests for each case (`settings/SettingsRepository.kt`, `LibraryRepairer.kt`)

### Accessibility, parity and moving to a new phone

- [X] T126 iOS uses the brand color as its accent (AccentColor with light and dark variants that each meet 4.5:1), so the empty states' next-step text passes WCAG AA; contrast audit in the iOS UI tests (`iosApp/MeTime/Resources/Assets.xcassets`, `ShellNavigationUITests.swift`)
- [X] T127 Android recovered and debug dialogs scroll their text, so nothing is cut off at the largest font size; UI test at font scale 2.0 (`StartupMessages.kt`, `DebugMenu.kt`)
- [X] T128 Move to a new phone (FR-027, FR-028, invariant 19): Android `android:allowBackup="true"` with `dataExtractionRules` (cloud backup and device transfer) and `fullBackupContent` that include `metime/library.db*` and exclude `cache/`, `quarantine/`, `backups/`, `downloads/`, `diagnostics/`; iOS marks the same directories `isExcludedFromBackup` when the core creates them. Tests: iOS unit test of the exclusion flags; Android instrumented backup/restore with `bmgr`; quickstart scenario for SC-011 (`AndroidManifest.xml`, `res/xml/`, `shared/src/iosMain/`, `quickstart.md`)

**Group notes (T126–T128)**: iOS accent #515EE7 (light, 5.12:1 on white) and #8C95F0 (dark,
7.67:1 on black); the contrast audit runs on all four areas in both appearances. The real
phone-to-phone transfer is a manual release check (quickstart.md 8a); automated tests cover the
Android backup rules and the iOS exclusion flags.

### Tests and debug tooling

- [X] T129 Test the real repair-to-message path: a debug launch option that damages or destroys the library before the core starts, UI tests on both platforms asserting the real recovered counts and the started-fresh message, and unit tests for the iOS `StartupNotice(report:)` mapping (`DebugOverrides.swift`, `DebugSettings.kt`, UI tests)
- [X] T130 Debug simulations can always be undone: blocking simulations (repairing, migration failed, couldn't start) are one-shot or show a debug-menu button on those screens; the Android failing-migration schema never stamps a library as version 2 (`DebugMenu.kt`, `FailingMigrationSchema.kt`, `DebugMenu.swift`, `RootView.swift`)

**Checkpoint**: every test above fails before its fix and passes after; all suites pass on both
platforms; a follow-up review finds no medium-or-higher issue.

---

## Phase 9: Follow-up review fixes (2026-11-28)

**Purpose**: Fix every medium-or-higher finding from the follow-up five-axis review of Phase 8
(core, Android, iOS and invariants reviewers). Each fix starts with a test that fails today;
new low findings go to `CLEANUP.md`.

### Data safety (core)

- [X] T131 Resuming after a half-finished quarantine never loses the damaged library's `-wal`: `QuarantineManager.moveInto` moves side files first and the main `.db` last; `resume()` always finishes the move before repairing; the staging swap moves any files at the library location aside instead of deleting them (invariant 1). Test: a WAL-mode library with uncheckpointed rows, only `library.db` moved, then `start()` recovers the WAL rows and keeps the `-wal` in quarantine (`LibraryOpener.kt`, `QuarantineManager.kt`, `DataSafetyTest.kt`)
- [X] T132 A failing repair never blocks every launch: check free space before repair's copies, turn storage errors in the repair path into a handled outcome, and cap automatic resumes (attempt count in the marker) so a deterministic failure falls back to a fresh library with a notice, keeping the quarantined copy (spec edge case, FR-010, FR-026). Test: full disk during repair returns a handled state; three failing launches then a fresh library (`LibraryOpener.kt`, `LibraryRepairer.kt`)
- [X] T133 A table that can't be read at all is reported as incomplete, not "0 skipped": `RecoveryReport` carries the tables of unknown size, and both apps say some items of that kind couldn't be recovered (T110 follow-up, invariant 6; contract update). Test with every query on `note` reporting corruption (`TolerantReader.kt`, `LibraryRepairer.kt`, `StartupState.kt`, both startup message files)

### Lifecycle and retry (both platforms)

- [X] T134 iOS returns after a cold launch apply the 24-hour rule: replace the first-activation skip with a "was backgrounded" flag set on `.background` and consumed on `.active`; testable through an `AppModel` function (FR-006). Test: created while active, background, active → `areaOnReturn` runs (`ShellView.swift`, `AppModel.swift`, `MeTimeTests`)
- [X] T135 Android records leaving the app even when the activity is destroyed: observe the process lifecycle once in `MeTimeApplication`; the shell publishes the area on screen to the session; the ON_START re-check runs there too (FR-006, T042). Test: Playlists, clock +23 h, `scenario.close()`, +2 h, relaunch → Playlists (`MeTimeApplication.kt`, `AppSession.kt`, `MeTimeShell.kt`, `ShellNavigationTest.kt`)
- [X] T136 "Try opening MeTime again" works: both "couldn't start" screens get a Try again button that restarts the core, and a failed session restarts automatically when the app returns to the foreground (invariant 12, FR-026). UI tests on both platforms with the one-shot `couldnt-start` simulation (`StartupMessages.kt/.swift`, `MeTimeApplication.kt`, `AppModel.swift`)
- [X] T137 Restarts and closes are serialized on both platforms: `AppCore.close()` becomes a `suspend` function that runs under the start mutex on the library dispatcher (so queued settings and navigation work finishes first and the close never runs on the main thread); iOS `restartCore` keeps a single restart task that later calls wait behind; `run` cancels only its own progress task (T122 follow-up, invariants 1, 14, 17). Tests: a core test closing during an in-flight `recordArea`; an iOS test with two concurrent restarts on a damaged library leaving exactly one live core and an intact library (`AppCore.kt`, `AppModel.swift`, `AppSession.kt`, `MeTimeTests`)

### Platform details

- [X] T138 A failed iOS backup-exclusion mark never blocks startup: read the flag first and set it only when needed; on failure log the type and continue (retried next launch). The `repair-pending` marker moves inside `quarantine/` (excluded on both platforms, and meaningless without the quarantined file), so a backup can never restore a stale marker beside a healthy library (invariant 19). Tests: a throwing `BackupExclusion` still gives `Ready`; `BackupExclusionTest` covers every file the core writes at the root (`IosPlatformServices.kt`, `LibraryOpener.kt`, `BackupExclusionTest.kt`)
- [X] T139 The low-storage banner meets WCAG AA in light and dark on both platforms (iOS "Dismiss" is 4.42:1 today); the contrast audit also runs with the banner shown (invariant 18) (`StartupMessages.swift`, `StartupMessages.kt`, `ShellNavigationUITests.swift`)

**Checkpoint**: every test above fails before its fix and passes after; all suites pass on both
platforms and in CI; another review finds no medium-or-higher issue.

**Implementation notes (Phase 9)**: a new `StartupState.RepairNeedsSpace` (both apps show "MeTime
needs more space" with Try again); `RecoveryReport.incomplete` names kinds lost in unknown
numbers; `AppCore.shutdown()` closes on the library thread after queued work (apps use it;
`close()` stays for tests). Android records leaving the app from a process-lifecycle observer in
`MeTimeApplication`; the shell publishes the area on screen directly (a `LaunchedEffect(area)`
proved unreliable for this). On iOS the low-storage banner now sits on each tab's content: on the
`TabView` it covered the Library headline, which the contrast audit caught once it ran with the
banner shown. Blocking debug simulations are one-shot per process, including launch arguments.

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: no dependencies.
- **Foundational (Phase 2)**: depends on Setup. Blocks all user stories.
- **US1 (Phase 3)**: depends on Foundational.
- **US2 (Phase 4)**: depends on Foundational. Its restyling tasks (T065, T066) build on US1's
  shell and empty states (T042, T043, T047, T048). The color engine, tokens and theme (T060–T064)
  can be built in parallel with US1.
- **US3 (Phase 5)**: depends on Foundational and on the Settings area roots from US1 (T044,
  T049). Independent of US2.
- **US4 (Phase 6)**: depends on Foundational and on the Your data entry rows from US3 (T081,
  T084). Its core services (T094–T097) and their tests only need Foundational.
- **Polish (Phase 7)**: after the stories being shipped are complete.

### User Story Dependencies

```text
Setup → Foundational ─┬─> US1 (P1, MVP) ─┬─> US2 restyle (P1)
                      │                  └─> US3 Settings UI (P2) ──> US4 UI (P3)
                      ├─> US2 color engine, tokens, theme (parallel)
                      ├─> US3 diagnostics, storage core (parallel)
                      └─> US4 export, erase core (parallel)
```

### Within Each User Story

- Tests are written first and MUST fail before implementation (Constitution V).
- Shared core before native UI. Native UIs on Android and iOS can proceed in parallel.
- Story checkpoint passes before moving on to the next priority.

### Parallel Opportunities

- Setup: T005–T011 in parallel once T001–T004 exist.
- Foundational: all tests T012–T018 in parallel; table definitions T021–T024 in parallel after
  T020; platform adapters T031–T033 in parallel.
- Every story: all test tasks marked [P] in parallel; Android and iOS UI tasks in parallel.
- Across stories: the shared core of US2, US3 and US4 can be built in parallel with US1's UI.

---

## Parallel Example: User Story 1

```bash
# Tests first, all together:
Task: "T035 NavigationStateStoreTest in shared/src/commonTest/kotlin/app/metime/core/navigation/"
Task: "T036 Android ShellNavigationTest in androidApp/src/androidTest/kotlin/app/metime/android/shell/"
Task: "T037 iOS ShellNavigationUITests in iosApp/MeTimeUITests/"
Task: "T038 Android StartupMessagesTest"  ;  Task: "T039 iOS StartupMessagesUITests"

# Then Android and iOS tracks side by side:
Task: "T041–T045 Android startup, shell, empty states, settings root, startup messages"
Task: "T046–T050 iOS startup, shell, empty states, settings root, startup messages"
```

## Parallel Example: User Story 4

```bash
# Core tests together:
Task: "T087 ExportSchemaContractTest"  ;  Task: "T088 ExportAtomicityTest"
Task: "T089 ExportPerformanceTest"     ;  Task: "T090 SalvageExportTest"
Task: "T091 EraseServiceTest"
# Then UI on both platforms together:
Task: "T098 Android ExportFlow + EraseConfirmation"  ;  Task: "T099 iOS ExportFlow + EraseConfirmation"
```

---

## Implementation Strategy

### MVP First (User Story 1 only)

1. Phase 1 Setup → Phase 2 Foundational.
2. Phase 3 US1: tests, then the shell on both platforms.
3. **Stop and validate**: quickstart.md scenarios 1–2 on both platforms. Demo the navigable,
   offline shell.

### Incremental Delivery

1. Foundation → US1 (MVP).
2. US2: visual identity and accessibility. Run the design review.
3. US3: Settings and opt-in diagnostics.
4. US4: export and erase.
5. Polish: performance, migration fixtures, release hardening, full quickstart run.

Each step ends at a checkpoint with all tests green and can be merged to `main` through its own
pull request (Constitution workflow: small PRs).

---

## Notes

- [P] tasks touch different files and have no dependency on unfinished tasks.
- [USn] labels trace each task back to its user story (Constitution IX).
- Commit after each task or logical group, with messages that explain why.
- Open decisions in plan.md (logo, support contact and privacy policy, Sentry DSNs in CI secrets,
  final app identifiers) use placeholders or interim values and don't block any task. Interim
  identifiers: `com.shohoud.metime` and `group.com.shohoud.metime`. The brand seed color is decided
  (#515EE7).

---

## Phase 10: Fixes from the review of US2–US4 and Polish (T108, open)

Found by the four-slice review of d880d78..663d8d0. Each fix needs a test that fails first.

- [X] T140 [HIGH] Sentry transactions skip the scrubber, and Sentry's own install IDs persist through opt-out and Erase (both platforms). Android: `beforeSendTransaction` (drop unless usage is on; null user, request and server; scrub tags and extras; strip `contexts.device.id`), delete `filesDir/INSTALLATION` in `stop()` and erase, `transportGate`, `shutdownTimeoutMillis = 0`. iOS: turn off file I/O, network, Core Data and user-interaction tracing and failed-request capture; scrub in `beforeSendSpan`; strip `device_app_hash` and the device ID; `shutdownTimeInterval = 0`; strip paths in threads and `debugMeta` too.
- [X] T141 [HIGH] The iOS CI release step can't pass: add `EXCLUDED_ARCHS[sdk=iphonesimulator*]: x86_64`, and keep `SimulatedFailureDriverFactory` (shared/src/iosMain IosPlatformServices.kt) out of the release binary.
- [X] T142 [HIGH] Export and salvage throw on I/O or corruption outside the try (ExportService.kt `workingCopy`, `drivers.open`, directory prep, DatabaseSource): check space first, then emit `Failed(NOT_ENOUGH_SPACE / IO_ERROR / LIBRARY_UNREADABLE)` instead of crashing.
- [X] T143 [MED] Turning diagnostics off can still send queued events (both platforms: `close()` flushes). Covered by the T140 transport settings.
- [X] T144 [MED] A failed opt-out leaves capture running: in `setConsent(false)`, stop diagnostics before persisting. Show save failures in Settings on both platforms.
- [X] T145 [MED] Diagnostics I/O at startup fails start and leaks the open connection (AppCore.attach, DiagnosticsController.installId; a malformed DSN in `SentryAndroid.init`): catch named errors, stay stopped, set `library` only after `attach` succeeds. Also call `stop()` unconditionally when both settings are off, and in eraseAll.
- [X] T146 [MED] After MigrationFailed, salvage picks a possibly stale backup: prefer `library.db`. After a recovery, use the reported quarantine file.
- [X] T147 [MED] Salvage drops rows without saying so: count skipped and unreadable rows, report them in `Completed` and in both UIs, and emit `Failed(LIBRARY_UNREADABLE)` when no table can be read. Pass the real clock to TolerantReader: its budget never fires.
- [X] T148 [MED] The scrubber leaks parts of paths that contain spaces, and of non-ASCII file names and emails: use Unicode-aware patterns, and treat a path as running to the end of the line or a delimiter.
- [X] T149 [MED] Export only http(s) `thumbnailUrl` values: data-model allows local image references.
- [X] T150 [MED] Erase failures are never shown (Android drops the `Deferred`; iOS only logs). Show `erase_failed`, and don't claim "data hasn't been deleted" after a partial erase.
- [X] T151 [MED] Android: an export that finishes in the background is never shared. Share only once the screen is resumed, and keep the Completed state.
- [X] T152 [MED] Android: `ShellScreenshotTest` doesn't compile (`MigrationFailedScreen(onExport = {})`). Re-record the baselines; add the disclosure, export, erase and licences screens.
- [X] T153 [MED] The release and secret checks pass vacuously: fail when the binary or dex is missing, match DSNs without a scheme (the xcconfig form), and don't skip `*.md`.
- [X] T154 [MED] The no-network tests can't catch a start request when no DSN is set: record "start requested" before the DSN check (both platforms). Remove the no-op `URLSessionConfiguration.default` line.
- [X] T155 [MED] The iOS privacy manifest lacks Sentry's SystemBootTime (35F9.1) declaration: the static link doesn't bundle Sentry's manifest.
- [ ] T156 Test follow-ups:
  - re-record the iOS Settings snapshots
  - the iPhone DebugMenu test: tap fixed by label; verify it
  - narrow `isUnderTabBar` to rows actually under the bar
  - iPad: the Library audit reports "Dynamic Type partially unsupported" on an unnamed UILabel
  - the Settings snapshot should use a fixed SettingsModel
  - commit an XCTest launch baseline
- [X] T157 [LOW] Items to triage into CLEANUP.md:
  - the Sentry licence download isn't checksummed
  - app-hang events are dropped when only crash reports are on
  - the usage disclosure promises handled errors that nothing captures yet
  - `LinkRow` crashes when no browser is installed
  - `export_progress` should be a plural
  - `storageFinal` is unused
  - reduce motion is read only once
  - give the benchmark build an `applicationIdSuffix`
  - a baseline-profile generator
  - StorageUsageService: guard `fs.list`
  - export reads aren't in a transaction
  - the Swift catch-alls in SettingsModel, AppModel and SentryBridge
  - `prepareFolders` still has a broad catch
  - the iOS `erase-pending` marker isn't backup-excluded
  - `EmojiCompat` font download

**Phase 10 notes**:
- Android transactions keep only launch and screen-load spans: Sentry 8.65's span descriptions are read-only.
- iOS transactions: `beforeSend` may not run for them in Sentry Cocoa. The device app hash is stripped from events; check a captured transaction envelope before release (CLEANUP.md).
- `FailingDatabaseDriverFactory` (the old `SimulatedFailureDriverFactory`) still ships in the iOS framework because Swift can't throw Kotlin exceptions. Only `#if DEBUG` code can select it.

---

## Change 2026-11-29: diagnostics on by default, Privacy at the end of Settings

Project owner's decision. Constitution III amended to 2.0.0; spec FR-016, FR-024, SC-008 and User
Story 3 updated.

- [X] T158 Core: crash reports and usage diagnostics default to on; an unreadable stored value
  is still off (it may be a damaged opt-out), and repair writes an explicit off. Tests updated
  first and seen failing.
- [X] T159 Android and iOS: Privacy is the last Settings section and explains what is sent, to
  whom and why; turning off needs no confirmation, turning back on shows the disclosure. The
  Settings, erase and no-network UI tests now cover the new defaults (nothing is sent with both
  off; only diagnostics are requested by default).
- [X] T160 Docs: research R11, docs/store-privacy.md, REVIEW_INVARIANTS 7–8, architecture, plan.
