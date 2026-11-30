# MeTime architecture

Kept current with the code (task T106). The original design is in
`specs/001-app-core-settings/plan.md` and `research.md`; the API between the apps and the core is
`specs/001-app-core-settings/contracts/shared-core-api.md`.

## Overview

MeTime is two native apps on one shared core:

- **iosApp**: SwiftUI, iOS/iPadOS 26+, Liquid Glass. `project.yml` (XcodeGen) is the source of
  truth for the Xcode project.
- **androidApp**: Jetpack Compose with Material 3 Expressive, Android 10+ (API 29).
- **shared**: Kotlin Multiplatform (`app.metime.core`). Compiles to an Android library and the
  `MeTimeCore` XCFramework; SKIE exposes flows, suspend functions and sealed types to Swift.

```text
SwiftUI app ─┐                              ┌─ Compose app
             └──> AppCore (composition root) <┘
                  library · settings · navigation · export · erase
                  colour engine · storage usage · diagnostics controller
                  ── PlatformServices (files, clock, free space, drivers, diagnostics bridge)
```

The UIs only call `AppCore`. They never touch the database, files or the diagnostics SDK
directly (Constitution VIII).

## Modules in the core

| Package | What it does |
|---------|--------------|
| `library` | Opens, checks (`quick_check`), repairs, migrates and quarantines the SQLite library (`LibraryOpener`, `LibraryRepairer`, `TolerantReader`, `LibraryMigrator`, `QuarantineManager`). |
| `settings` | Typed settings stored in the library (`SettingsRepository`); consent fails closed. |
| `navigation` | The last area and the 24-hour rule (`NavigationStateStore`). |
| `export` | Streaming JSON export and "export what can be read" (`ExportService`, `DatabaseSource`, `SalvageSource`); format in `docs/export-format.md`. |
| `erase` | Resumable erase of everything in app storage (`EraseService`). |
| `color` | Palettes from artwork or a seed with guaranteed WCAG AA contrast (`ContentColorEngine`, `Contrast`). |
| `storage` | Storage used by MeTime (`StorageUsageService`). |
| `diagnostics` | Starts and stops opt-in diagnostics to match the settings, and scrubs every event (`DiagnosticsController`, `DiagnosticsScrubber`). |
| `platform` | Interfaces each app implements: files and locations, clock, free space, database drivers, backup exclusion, diagnostics bridge. |

All database work runs on one library thread inside `AppCore`; callers never block on it.

## Startup

`AppCore.start()` runs the startup steps in order, then opens the library:

1. Finish an interrupted erase (the `erase-pending` marker).
2. Delete temporary files left by an interrupted export.
3. Open the library: finish an interrupted repair, check integrity, repair into a fresh file if
   damaged (keeping the damaged copy in `quarantine/`), back up and migrate if the schema is old.
4. Apply the stored privacy settings to diagnostics, then return a `StartupState`: `Ready`,
   `ReadyLowStorage`, `LibraryRecovered`, `MigrationFailed` or `RepairNeedsSpace`.

Unexpected errors propagate, and each app shows "MeTime couldn't start" with Try again.

## Each app

| | Android | iOS |
|-|---------|-----|
| Composition | `MeTimeApplication` holds the session (`AppSession`) and restarts the core serially | `AppModel` holds the core and serializes restarts and erase |
| Shell | `MeTimeShell`: `NavigationSuiteScaffold`, bar / rail / drawer by window size | `ShellView`: `TabView` with `.sidebarAdaptable`, sidebar first on iPad |
| Theme | `theme/` maps the colour engine's palettes onto Material 3 | `Theme/` maps them to SwiftUI colours and tint |
| Tokens | Generated `Tokens.kt` | Generated `Tokens.swift` |
| Diagnostics | `SentryBridge` (Sentry auto-start removed from the manifest) | `SentryBridge` (vendored Sentry xcframework, `scripts/fetch-sentry.sh`) |
| Debug tooling | `src/debug` source set | `#if DEBUG` in `MeTime/Debug` |

Design tokens live in `design/tokens.json`; `./gradlew generateTokens` writes both apps' token files
(both builds run it, and CI fails if they're stale). Illustrations are SVGs in
`design/illustrations/`, converted by `scripts/convert-illustrations.py`.

## How to

**Add a setting**: add its key and default to `SettingsRegistry`, a typed accessor to
`SettingsRepository`, then the row on both Settings screens. Only add it with the feature that
ships it (FR-017). Privacy settings need a disclosure and a `consentedAt`.

**Change the database schema**: edit the `.sq` files, add a numbered migration (`.sqm`), bump
`LibrarySchema.version`, and add the previous version's fixture database to
`shared/src/commonTest/resources/fixtures/` (`./gradlew :shared:generateFixtures`).
`MigrationFixturesTest` migrates every fixture and checks every row survives;
`verifySqlDelightMigration` checks the migrations match the schema.

**Add something that sends data off the device** (Constitution III v2.1). Two kinds:

- *Collection* (crash reports, diagnostics, analytics, experiments): its own setting with a
  disclosure, off by default unless it's crash reports or technical diagnostics, through a
  platform bridge.
- *Needed for app functionality* (for example the Library loading an item's picture from its own
  address, or later its details): no setting, but only what the feature needs, only to where the
  content comes from, only when needed, with no cookies, referrer or identifiers, never notes or
  local file names, and listed in the privacy policy (review invariant 20 shows how pictures do it).

Either way, keep `NoNetworkTrafficTest` / `NoNetworkUITests` passing (nothing sent with every
setting off and no such feature in use; only diagnostics requested by default), and update
`docs/store-privacy.md` and the privacy manifest.

## Tests

| Where | What |
|-------|------|
| `shared/src/commonTest` | Core logic on JVM and the iOS simulator |
| `shared/src/jvmTest` | Export schema contract, export performance, migration fixtures |
| `androidApp/src/androidTest` | Compose UI, accessibility checks, adaptive layout, no-network, export/erase |
| `androidApp/src/test` | Roborazzi screenshots (baselines in `src/test/screenshots`) |
| `androidApp/benchmark` | Startup benchmark with the 10,000-item library |
| `iosApp/MeTimeTests` | Swift Testing, snapshot tests (`__Snapshots__`) |
| `iosApp/MeTimeUITests` | XCUITest: navigation, accessibility audits, iPad layout, settings, export/erase, launch time |
