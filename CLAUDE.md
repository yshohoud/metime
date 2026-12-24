# MeTime – working notes

MeTime is a save-for-later app for iOS/iPadOS and Android. The governing rules are in
`.specify/memory/constitution.md`. Features 001–005 are complete and merged: `specs/001-app-core-settings/`,
`specs/002-library-screen/`, `specs/003-share-to-save/`, `specs/004-open-library-item/` and
`specs/005-podcast-blog-feeds/` (its on-device checks, T075 and T095, are still to run).

## Layout

| Path | What it is |
|------|------------|
| `shared/` | Kotlin Multiplatform core (domain, library database, settings, export, erase). Package `app.metime.core`. |
| `androidApp/` | Android app, Jetpack Compose + Material 3. Package `app.metime.android`. |
| `iosApp/` | iOS/iPadOS app, SwiftUI. `project.yml` is the source of truth for `MeTime.xcodeproj`. |
| `design/` | Design tokens (`tokens.json`) and illustration SVGs, generated into both apps. |
| `scripts/` | Token/illustration generators, Sentry fetch, licence list, release and secret checks. |
| `docs/` | Architecture notes, review invariants, roadmap (`docs/roadmap.md`), design reviews. |
| `specs/` | Spec Kit feature specs, plans and tasks. |

Architecture and how-tos (adding a setting, a migration, anything that sends data): `docs/architecture.md`.

## Commands

```bash
./gradlew :shared:jvmTest                 # fast core tests
./gradlew :shared:allTests                # core tests on JVM + iOS simulator
./gradlew detekt ktlintCheck              # Kotlin static analysis (ktlintFormat to fix style)
./gradlew :androidApp:assembleDebug       # Android build
./gradlew :androidApp:connectedDebugAndroidTest   # Android UI tests (needs an emulator)
./gradlew :androidApp:verifyRoborazziDebug        # Android screenshot tests (recordRoborazziDebug to update)
./gradlew :benchmark:connectedBenchmarkAndroidTest  # Android startup benchmark (real device for real numbers)
./gradlew generateTokens                  # after editing design/tokens.json
python3 scripts/convert-illustrations.py  # after editing design/illustrations/*.svg
swift scripts/render-app-icon.swift       # after editing design/app-icon.jpg (both apps' icons and the iOS launch picture; needs cwebp)
(cd iosApp && xcodegen)                   # regenerate the Xcode project after editing project.yml
xcodebuild -project iosApp/MeTime.xcodeproj -scheme MeTime \
  -destination 'platform=iOS Simulator,name=iPhone 17' test
swiftlint --strict                        # Swift static analysis
# iOS snapshot references come from CI: run the iOS workflow with record_snapshots, then commit the artifact
```

Tools: JDK 21, Android SDK (compile SDK 37.2), Xcode 26+, `brew install gradle swiftlint xcodegen`.

## Conventions

- Work on a branch and merge to `main` through a pull request. Never commit to `main` directly.
- Write tests first for core logic and see them fail (Constitution V).
- Tests act and check through the app's own code: the core entry points the apps call (`core.items.delete`,
  `core.music.addFolder`, …) and what the app shows (`core.libraryFeed`, `core.music.album`), never by writing or
  reading database rows. Only schema, migration and damage tests (data the app can't produce) touch tables, with a
  comment saying why.
- Review changes with the code-reviewer agent before pushing; fix every medium or higher finding.
  Check every change against `docs/REVIEW_INVARIANTS.md`.
- Bugs, security issues or stale config found outside the current task go in `CLEANUP.md`
  (never include secret values).
- No catch-all error swallowing (Constitution XI). Catch specific exceptions only.
- Prefix feature-specific constants with the feature's name or an abbreviation of it
  (`PLAYLIST_NAME_LIMIT`, not `NAME_LIMIT`), even inside a feature object. Shared constants need none.
- Never log titles, URLs, file paths, notes or account IDs (Constitution X).
- Secrets (Sentry DSNs) come from CI secrets or local, untracked config. Never commit them.
- Each release that changes the database schema MUST add a fixture database to
  `shared/src/commonTest/resources/fixtures/` (`./gradlew :shared:generateFixtures`);
  `MigrationFixturesTest` migrates every fixture and checks every row survives (T102).
- Nothing leaves the device except crash reports and usage diagnostics (on by default, can be
  turned off), opt-in collection, and requests needed for app functionality with no identifiers
  (Constitution III v2.1); the no-network tests guard the defaults. See `docs/store-privacy.md`.
- Run `./scripts/fetch-sentry.sh` once before the first iOS build (and in CI): it downloads the
  checksum-verified Sentry xcframework, which isn't committed. Xcode needs it before build scripts run. The Sentry DSN comes from `SENTRY_DSN_ANDROID` / `iosApp/Config/Secrets.xcconfig`.
- Interim app identifiers: `com.shohoud.metime`, App Group `group.com.shohoud.metime`.
