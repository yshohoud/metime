# MeTime – working notes

MeTime is a save-for-later app for iOS/iPadOS and Android. The governing rules are in
`.specify/memory/constitution.md`; the current feature is `specs/001-app-core-settings/`.

## Layout

| Path | What it is |
|------|------------|
| `shared/` | Kotlin Multiplatform core (domain, library database, settings, export, erase). Package `app.metime.core`. |
| `androidApp/` | Android app, Jetpack Compose + Material 3. Package `app.metime.android`. |
| `iosApp/` | iOS/iPadOS app, SwiftUI. `project.yml` is the source of truth for `MeTime.xcodeproj`. |
| `design/` | Shared brand tokens and illustrations. |
| `docs/` | Architecture notes, review invariants, roadmap (`docs/roadmap.md`), design reviews. |
| `specs/` | Spec Kit feature specs, plans and tasks. |

## Commands

```bash
./gradlew :shared:jvmTest                 # fast core tests
./gradlew :shared:allTests                # core tests on JVM + iOS simulator
./gradlew detekt ktlintCheck              # Kotlin static analysis (ktlintFormat to fix style)
./gradlew :androidApp:assembleDebug       # Android build
./gradlew :androidApp:connectedDebugAndroidTest   # Android UI tests (needs an emulator)
(cd iosApp && xcodegen)                   # regenerate the Xcode project after editing project.yml
xcodebuild -project iosApp/MeTime.xcodeproj -scheme MeTime \
  -destination 'platform=iOS Simulator,name=iPhone 17' test
swiftlint --strict                        # Swift static analysis
```

Tools: JDK 21, Android SDK (compile SDK 37.2), Xcode 26+, `brew install gradle swiftlint xcodegen`.

## Conventions

- Work on a branch and merge to `main` through a pull request. Never commit to `main` directly.
- Write tests first for core logic and see them fail (Constitution V).
- Review changes with the code-reviewer agent before pushing; fix every medium or higher finding.
  Check every change against `docs/REVIEW_INVARIANTS.md`.
- Bugs, security issues or stale config found outside the current task go in `CLEANUP.md`
  (never include secret values).
- No catch-all error swallowing (Constitution XI). Catch specific exceptions only.
- Never log titles, URLs, file paths, notes or account IDs (Constitution X).
- Secrets (Sentry DSNs) come from CI secrets or local, untracked config. Never commit them.
- Each release that changes the database schema adds a fixture database to
  `shared/src/commonTest/resources/fixtures/` (see T102).
- Interim app identifiers: `com.shohoud.metime`, App Group `group.com.shohoud.metime`.
