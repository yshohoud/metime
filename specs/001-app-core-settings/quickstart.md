# Quickstart & Validation: App Core & Settings Screen

**Feature**: [spec.md](./spec.md) | **Plan**: [plan.md](./plan.md)

How to build MeTime and prove this feature works end to end. Commands assume the project layout in
[plan.md](./plan.md#source-code-repository-root). Exact commands are kept current in `CLAUDE.md`.

## Prerequisites

- macOS with the current **Xcode** (iOS 26 SDK or later) and iOS simulators for an iPhone and an
  iPad.
- **JDK 21** and the **Android SDK** (latest platform, plus an emulator image for API 29 and the
  latest API), with a phone and a tablet emulator.
- One real mid-range device per platform for performance checks (SC-001).

## Build and test

```bash
# Shared core: unit, migration, export-contract and color-contrast tests (JVM + iOS simulator)
./gradlew :shared:allTests

# Android: build, static analysis, unit and UI/screenshot tests
./gradlew :androidApp:assembleDebug :androidApp:lint detekt ktlintCheck
./gradlew :androidApp:connectedDebugAndroidTest   # needs a running emulator

# iOS: build and run UI tests (builds the shared XCFramework first)
xcodebuild -project iosApp/MeTime.xcodeproj -scheme MeTime \
  -destination 'platform=iOS Simulator,name=iPhone 17' test
swiftlint --strict iosApp
```

Expected: all commands succeed with no test failures and no lint errors. This is the merge gate.

## Validation scenarios

Each scenario maps to the spec. Run them on both platforms, on a phone and a tablet.

### 1. First launch offline (User Story 1, FR-002, FR-004, FR-007, SC-002)

1. Install a fresh build. Turn on airplane mode.
2. Open the app.

**Expected**: the Library opens directly with its designed empty state. There's no sign-in,
onboarding or permission prompt.

### 2. Navigation and last area (User Story 1, FR-003, FR-006)

1. Visit Library, Playlists, Insights and Settings. Each opens in one tap and shows its designed
   empty state.
2. Open Playlists, force-quit, reopen → **Playlists** is shown.
3. Use the debug clock override (debug builds only) to move time forward 25 hours, reopen →
   **Library** is shown.

### 3. Native and striking, with accessibility (User Story 2, FR-012–FR-015d, SC-004)

1. Switch light ↔ dark while the app is open: it follows immediately.
2. Set the largest text size, turn on the screen reader, turn on Reduce Motion and Reduce
   Transparency (iOS) or Remove animations (Android), and set a right-to-left language. Visit
   every screen.
3. Rotate a tablet in each area.

**Expected**: nothing is cut off, every control is announced and works, decorative motion and
translucency are replaced by still, opaque versions, layouts mirror, tablet layouts use a
sidebar or rail. The automated accessibility audits in the UI test suites pass.

### 4. Design review (User Story 2 scenario 6, SC-009, SC-010)

Put MeTime next to the platform's reference apps (see the spec's Design Direction) and walk
through the main areas and Settings with the project owner and at least two test users. Record
the results in `docs/design-reviews.md`.

### 4a. First-time user usability test (SC-003)

With at least five people who have never seen MeTime, ask each to find Library, Playlists,
Insights and Settings, without help. Time each one. **Expected**: at least 90% find every area
within 10 seconds. Record results in `docs/design-reviews.md`.

### 5. Settings persist and privacy defaults (User Story 3, FR-016–FR-019, SC-008)

1. On a fresh install, open Settings → Privacy: both options are **off**.
2. Run a full walkthrough with a network monitor (Proxyman/Charles, or the network-check UI test).
   **Expected**: no requests at all.
3. Turn on Crash reports: a disclosure explains what's sent, to whom (Sentry) and why. Cancel →
   it stays off. Confirm → it's on.
4. Force-quit, reopen offline: the setting is still on. Turn it off: capture stops immediately.
5. Check Storage shows a total, and About shows version, privacy policy, licenses and support.
6. Confirm there are no Settings entries for unreleased features.

### 6. Export (User Story 4, FR-020, FR-021, SC-006)

1. Load the 10,000-item sample library (debug menu → "Load sample library", which copies a
   fixture database that is bundled only in debug builds).
2. Settings → Your data → Export. **Expected**: progress is shown, it completes in under 30
   seconds on a mid-range device, and the share/save sheet opens.
3. Validate the saved file:

   ```bash
   npx ajv-cli validate --spec=draft2020 \
     -s specs/001-app-core-settings/contracts/library-export.schema.json \
     -d MeTime-Export-*.json
   ```

   **Expected**: valid. Counts match the sample library.
4. Start an export and force-quit halfway. Reopen: no export file is offered, and starting again
   works.
5. Erase the library, then export: a valid file with empty `items` is produced.

### 7. Erase (User Story 4, FR-022, FR-023, SC-007)

1. With the sample library loaded, choose Erase all data. **Expected**: the confirmation lists
   what will be deleted, says files in your own folders aren't touched, and needs a second,
   deliberate action.
2. Confirm. **Expected**: the app returns to the first-launch state.
3. Inspect app storage (Xcode → Devices → Download Container, or `adb shell run-as`): no
   database, backups, caches or diagnostics ID remain.
4. Interrupted erase: use the debug "Stop erase halfway" switch, relaunch → the erase completes
   before the Library appears.

### 8. Upgrade, migration failure and damaged library (FR-009, FR-010, SC-005)

These run as automated tests in `shared/src/commonTest` with fixture databases. To check
manually in a debug build:

1. Debug menu → "Simulate migration failure", relaunch. **Expected**: a message that the library
   couldn't be updated, previous data is kept, salvage export is offered.
2. Load the sample library, then debug menu → "Corrupt library file" (damages a range of pages),
   relaunch. **Expected**: a "Repairing your library…" progress screen, then the library opens
   with the undamaged items. A message states how many items, playlists and notes were recovered
   and skipped, and that the damaged copy was kept. "Export what can be read" produces a file
   with `"salvage": true`.
3. Debug menu → "Destroy library file" (overwrites the header), relaunch. **Expected**: the
   message says the library was started fresh, an empty library opens, and the damaged copy is
   still in `quarantine/`.

### 8a. Moving to a new phone (FR-027, FR-028, SC-011)

Automated checks cover the configuration (Android `BackupRulesTest`, iOS `BackupExclusionTest`).
Confirm the real transfer by hand before release:

1. Load the 10,000-item sample library on the old device (debug menu).
2. **Android**: on an emulator or device with backup enabled, run
   `adb shell bmgr enable true`, `adb shell bmgr backupnow com.shohoud.metime`, then reinstall the
   app (or set up a second device from that Google account, or use device-to-device transfer during
   setup). **iOS**: back up the simulator or device (Finder encrypted backup or iCloud), then
   restore it to another device, or use Quick Start.
3. Open MeTime on the new device. **Expected**: the same 10,000 items, playlists, notes and
   settings; no `cache/`, `quarantine/`, `backups/`, `downloads/` or `diagnostics/` content.
   Record the result in `docs/design-reviews.md` under release checks.

### 9. Performance (SC-001)

With the 10,000-item sample library on a mid-range device, measure a cold start to a usable
Library (Xcode Instruments "App Launch", Android Macrobenchmark `StartupBenchmark`).
**Expected**: ≤ 2 s cold, ≤ 1 s from the background.

Debug menus and clock overrides are compiled out of release builds (Constitution X).
