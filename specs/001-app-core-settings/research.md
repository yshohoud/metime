# Research: App Core & Settings Screen

**Feature**: [spec.md](./spec.md) | **Plan**: [plan.md](./plan.md) | **Date**: 2026-11-28

Each entry resolves an open question from the plan's Technical Context. Version numbers are
minimums; each dependency is pinned to the latest stable release at implementation time and kept
current under Constitution X (security releases within 14 days).

---

## R1. Overall app architecture and UI technology

**Decision**: Native UI on each platform with a shared core in **Kotlin Multiplatform (KMP)**.

- **iOS / iPadOS**: Swift 6 + **SwiftUI**, built with the current Xcode SDK, so Apple's current
  design language (Liquid Glass) comes from the system components themselves.
- **Android**: Kotlin + **Jetpack Compose** with **Material 3** (the Expressive components and
  motion scheme).
- **Shared core** (`shared/`): Kotlin Multiplatform module containing the domain model, library
  storage and migrations, settings, navigation state, export, erase, storage usage and the
  content-color engine. It compiles to an Android library and an iOS XCFramework.

**Rationale**:

- The constitution's User Experience rule requires each platform's own conventions and current
  design language, and the reference apps (Flighty, Gentler Streak, Apple Music, Pixel Weather,
  Pocket Casts) depend on platform-specific motion, materials and system integrations (Live
  Activities, widgets, Material You). Only the platforms' own UI toolkits provide these
  completely and on day one of each OS release.
- Constitution IV requires domain logic to be "written once, or specified once and verified by
  shared tests". KMP lets it be written once and tested once, while both UIs stay fully native.
- Constitution VIII requires domain code that doesn't depend on UI frameworks or platform APIs.
  KMP's `commonMain` enforces this at compile time: platform APIs are only reachable through
  `expect`/`actual` adapters.
- Later features need extensions that run in their own process (iOS Share Extension, widgets,
  Live Activities). A SwiftUI app can host these natively and link the same shared framework.

**Alternatives considered**:

| Option | Rejected because |
|--------|------------------|
| Flutter | Draws its own widgets. Liquid Glass and Material 3 Expressive are imitations that lag OS releases, conflicting with the User Experience rule. Share extensions and widgets still need native code. |
| React Native / Expo | Closer to native, but platform-specific materials, motion and new system components arrive late or through third-party bridges. Adds a JavaScript runtime and a third language for extensions. |
| Compose Multiplatform (shared UI on iOS too) | The iOS UI would be Compose-drawn, not SwiftUI, so it wouldn't feel native on iOS or get Liquid Glass. |
| Two fully separate native apps, logic duplicated | Duplicates migrations, export format, sync rules and the color engine, which Constitution IV explicitly warns against; doubles the test burden for the riskiest code. |

---

## R2. Minimum OS versions

**Decision**: **iOS / iPadOS 26** minimum. **Android 13 (API 33)** minimum, targeting the latest
API level. (Raised from Android 10, API 29, by the project owner on 2026-12-03.)

**Rationale**:

- iOS 26 introduced Liquid Glass. Supporting only iOS 26 and later (the current and previous
  major versions in late 2026) means one look to design and test, rather than a Liquid Glass and
  a pre-Liquid Glass variant. iOS adoption of the previous major version is typically very high
  within a year.
- On Android, Compose and Material 3 work on API 21+, but API 29 gives scoped storage, the Storage
  Access Framework behavior needed by local folders, and system dark theme. Dynamic wallpaper
  color (Android 12+) is not needed because MeTime takes color from content.

**Alternatives considered**: iOS 18 minimum (doubles visual QA for the most visible part of the
app); Android API 26 (small extra reach, older storage behaviors to work around).

---

## R3. Local database and migrations

**Decision**: **SQLite** via **SQLDelight** in the shared core, with numbered `.sqm` migration
files, schema verification in tests, and full-text search available for later features.

- The database file lives in the app's private storage. On iOS it lives in an **App Group
  container** shared with future extensions (Share Extension, widgets), and the database runs in
  WAL mode, so the app and extensions can read and write safely.
- The schema version is SQLite's `user_version`. MeTime's export format version is separate
  (see R7).

**Rationale**:

- SQL-first schema and hand-written migrations make every format change explicit and reviewable,
  which suits Constitution V ("every migration has a test") and the Data durability constraint.
- SQLDelight can verify that migrations produce the same schema as a fresh install, and can open
  old fixture databases in tests.
- SQLite handles 10,000+ items with indexes easily (Performance constraint) and is proven in iOS
  extensions with tight memory limits.

**Alternatives considered**:

| Option | Rejected because |
|--------|------------------|
| Room (KMP) | Also viable. Annotation-based schema hides SQL and its auto-migrations are easy to accept without review. SQLDelight's explicit migrations fit the durability rules better. |
| Core Data / SwiftData + Room | Two databases with two migration histories breaks Constitution IV. |
| Realm | Device Sync is discontinued and the local database's future is uncertain. |
| Key-value or JSON files | No queries, indexes or transactions; can't meet the 10,000-item performance rule. |

---

## R4. Safe migrations and unreadable databases (FR-009, FR-010)

**Decision**:

1. **On every launch**, the core opens the database and runs `PRAGMA quick_check`.
2. **Before a migration**, the core copies the database file to
   `library-backup-v{oldVersion}.db` (using SQLite's online backup), then runs all pending
   migrations in a single transaction.
3. **If a migration fails**, the transaction rolls back, the backup is kept, the app opens with a
   "library couldn't be updated" message, and nothing is overwritten. The next release with a
   fix can retry.
4. **If the integrity check fails**, the core repairs the library automatically (spec
   Clarifications, FR-010):
   1. The damaged file (with its `-wal`/`-shm`) is moved, never deleted, to
      `quarantine/library-{timestamp}.db`.
   2. A new library is created at the current schema version.
   3. A **tolerant reader** opens the quarantined copy read-only and copies it table by table, in
      dependency order (`content_item`, `note`, `playlist`, `playlist_entry`,
      `engagement_event`, `setting`), reading in `rowid` ranges. A range that fails with SQLite's
      corruption error is split in half and retried until single bad rows are isolated and
      skipped. Only the corruption error is caught; anything else propagates (Constitution XI).
   4. Every copied row passes the same domain validation as normal writes. Rows that fail it, or
      whose parent row wasn't recovered (for example a note whose item is lost), are skipped and
      counted.
   5. The result is a `RecoveryReport` with recovered and skipped counts per table. If nothing at
      all could be read, the new library is simply empty.
   6. Progress is reported while it runs. The whole repair has a 30-second budget for a
      10,000-item library on a mid-range device. If the budget runs out, what has been copied so
      far is kept, the rest is counted as skipped, and the app opens.
   7. The app opens with the recovered library and a message stating what was recovered, that
      some data may be missing, and offering "Export what can be read" (a salvage export from the
      quarantined copy, which may hold rows that failed validation) and "Contact support".
5. Backups are removed only after the next successful launch on the new version. Quarantined
   copies are kept until the user erases all data.

The same tolerant reader powers the salvage export (R7) and recovery, so there is one
implementation and one set of tests for reading damaged databases.

**Rationale**: Meets "a failed migration leaves previous data intact", "never delete an unreadable
library" and the clarified requirement to repair automatically, while keeping the app usable and
being honest about what was lost.

**Alternatives considered**: Refusing to start until the library is fixed (blocks the user
entirely); starting with an empty library and only offering export (loses the user's library
from their point of view; rejected in the spec clarifications); SQLite's built-in recovery
extension (`sqlite3_recover`, behind the CLI's `.recover`), which can rescue more from damaged
pages but isn't compiled into the system SQLite on iOS or Android and would mean bundling our own
SQLite build. That can be reconsidered if field data shows the tolerant reader recovers too
little.

---

## R5. Settings storage

**Decision**: Settings live in a `setting` table in the same database (key, JSON value,
updated-at), exposed through a typed `SettingsRepository` with defaults defined in code.

**Rationale**: FR-019 makes settings part of the library: exported, erased and synced with it.
One store means one migration history and one erase path. Settings are read once at startup and
then observed as a stream, so they are fast enough.

**Alternatives considered**: UserDefaults/DataStore (a second store to keep consistent with the
library, export and erase); a settings file (no transactions).

---

## R6. Navigation and last-used area (FR-003, FR-006)

**Decision**:

- **iOS**: SwiftUI `TabView` with the sidebar-adaptable style, so phones get a tab bar and iPads
  get a sidebar, both with Liquid Glass.
- **Android**: Compose `NavigationSuiteScaffold`, which switches between a navigation bar
  (phones), a navigation rail (medium width) and a drawer (large screens) automatically.
- **Last-used area**: stored as a setting (`nav.last_area` with a timestamp) whenever the user
  changes area and whenever the app goes to the background, so the timestamp is when the user last
  left the app. On launch, the shared `NavigationStateStore` returns that area if it was saved
  less than 24 hours ago, or Library otherwise. The rule lives in the shared core so both
  platforms behave identically.

**Rationale**: Uses each platform's standard adaptive top-level navigation (FR-003, FR-015)
instead of custom navigation.

---

## R7. Export format (FR-020, FR-021)

**Decision**: A single **JSON** file (`MeTime-Export-YYYY-MM-DD.json`) described by a published
**JSON Schema** ([contracts/library-export.schema.json](./contracts/library-export.schema.json)),
with its own `formatVersion` starting at 1.

- The export is written with a streaming writer to a temporary file in the app's cache, flushed
  and then atomically renamed to its final name, and only then offered in the system share/save
  sheet. An interrupted export leaves only a temporary file, which is cleaned up on next launch.
- Local-folder items include their title, metadata and notes, but never the file, its name, its
  location or the platform reference (`local_ref`), because the export may be uploaded anywhere
  (Constitution III). Downloads are not included.

**Rationale**: JSON is open, human-readable, documented by a schema, and readable by almost any
tool. Streaming keeps memory flat for 10,000+ items (SC-006). Atomic rename satisfies FR-021.

**Alternatives considered**: RSS/Atom (holds items and links only, with no place for
playlists, progress, engagement history or settings without a custom extension that feed readers
ignore; planned instead as a later one-way "export links for other apps" option alongside
Netscape bookmarks HTML and CSV); CSV (can't represent playlists, notes and nested metadata in one
file); a ZIP of several files (less human-readable, and the spec requires one file); SQLite file
copy (not human-readable or documented).

---

## R8. Erase all data (FR-022, FR-023)

**Decision**: Erasing is a resumable, marker-based operation in the shared core:

1. Write an `erase-pending` marker file to app storage.
2. Close the database, then delete the database and its WAL/SHM files, backups, quarantine,
   downloads, caches and temporary exports. Revoke any persisted local-folder permissions (once
   that feature exists). Clear app-owned preferences on each platform.
3. Delete the marker last.

On every launch, if the marker exists, the core finishes the erase before opening the library.
Files in the user's own folders are never touched because the core only deletes inside app-owned
directories.

**Rationale**: Satisfies "an interrupted erase completes on the next launch" with a simple, testable
mechanism.

---

## R9. Content color and contrast (FR-015a, FR-015b)

**Decision**: A shared **content-color engine** in the core, based on Google's open-source
**Material Color Utilities** algorithms (quantization, scoring and HCT tonal palettes, via a KMP
port such as MaterialKolor or a vendored port):

- Input: a downsampled image (pixels supplied by each platform) or a seed color.
- Output: a light and a dark palette (background, surface, primary, on-colors).
- Every on-color pair is checked against WCAG 2.1 AA (4.5:1 for text, 3:1 for large text and
  controls), and tones are shifted until it passes.
- No artwork → palettes from the MeTime brand seed color.

Each platform maps the palette onto its own system: a Compose `ColorScheme` on Android, and
SwiftUI colors and tints on iOS (system materials such as Liquid Glass stay untouched).

**Rationale**: One implementation and one set of contrast tests guarantee FR-015b on both
platforms. It is the same color science behind Material You, adapted to color from content
instead of the wallpaper.

**Brand seed color**: `brandSeed` = **#515EE7** (RGB 81, 94, 231), chosen by the project owner
(replacing an earlier #557AE6). Its contrast is 5.12:1 against white and 4.10:1 against black. So
in the light theme it passes AA for body text both as a background under white text and as text
on white, and the engine can use the seed itself as `primary`. In the dark theme it falls just
short of 4.5:1 on near-black surfaces, so the engine uses a lighter tone from its tonal palette
as the dark `primary` for text and small icons; the seed stays usable for large elements
(3:1). `ContentColorEngineTest` (T053) includes
the brand palette in its contrast checks.

---

## R10. Motion, materials and accessibility settings (FR-014, FR-015c)

**Decision**: Each UI reads the system settings and adapts:

- **iOS**: `accessibilityReduceMotion`, `accessibilityReduceTransparency`, Dynamic Type and
  `layoutDirection` from the SwiftUI environment. Liquid Glass and system materials already fall
  back to opaque when Reduce Transparency is on.
- **Android**: the system animator duration scale and the "Remove animations" setting, font scale
  and layout direction. Decorative transitions use Material 3's motion scheme and are switched
  to simple fades or no motion when animations are off.

Strings are externalized from the start (String Catalogs on iOS, `strings.xml` on Android), so
translation and right-to-left languages work later without restructuring.

---

## R11. Crash reports and usage diagnostics (FR-016, FR-024, FR-025)

**Decision**: **Sentry** (native SDKs behind each app's bridge), **on by default** for crash
reports and usage diagnostics (Constitution III v2.0, 2026-11-29), and **not initialized at all**
once the user turns both off.

- **Crash reports** setting → enables crash and unhandled-error capture.
- **Usage diagnostics** setting → enables handled-error reports and performance timings
  (launch time, screen load), which are used to check SC-001.
- A strict scrubbing hook removes library contents, titles, URLs, file names, paths, notes and
  account IDs before any event is sent. User IDs and IP-based data are disabled; only device
  model, OS version, app version and a per-install random ID that is reset by Erase are sent.
- Turning a setting off stops capture immediately and deletes any queued, unsent events.
- Disclosure text in the confirmation dialog names Sentry as the recipient.

**Rationale**: Constitution III (v2.0) allows crash reports and technical diagnostics by default
with an opt-out in Settings; not starting the SDK at all when both are off means no network
traffic (SC-008). Sentry supports KMP, has
client-side scrubbing hooks and can be self-hosted later if needed.

**Provider decision** (project owner, 2026-11-28): **Sentry** for crash reports and diagnostics,
using hosted sentry.io, with server-side data scrubbing turned on as a second layer. The Sentry
organization `yasser-jf` stores data in Sentry's **US region** (the owner chose to keep it rather
than create a new EU organization; it can be revisited before launch). Two projects exist:
`metime-android` (Android) and `metime-ios` (Apple iOS), one per platform, each with its own DSN. **PostHog** (EU cloud) is the chosen provider for product analytics, feature flags and A/B
experiments. It is reached through its own adapter and its own opt-in setting under Constitution
III's third-party service rules, and is added by the feature that introduces product analytics.
Sentry records the active PostHog flag variants on error events, so a variant that causes crashes
shows up. Both providers also cover web and desktop, which keeps future platforms on the same
services.

**Alternatives considered**: Google Firebase (Crashlytics, Analytics, Remote Config, A/B Testing),
allowed by Constitution v1.5.0 and free, but rejected because Crashlytics has no web support and
Firebase has no production desktop support; it starts collecting automatically unless carefully
configured; it has no pre-send scrubbing hook; and its data is mostly stored in the US.
TelemetryDeck (privacy-first, but no feature flags or experiments). Statsig (strong experiments,
but uncertain product direction after its acquisition). No crash reporting (blind to crashes in
the field; the opt-in setting is required by the spec anyway).

---

## R12. Storage usage (FR-016 Storage)

**Decision**: A shared `StorageUsageService` adds up the sizes of app-owned directories (the
database with WAL/SHM, backups, quarantine, caches and, later, downloads) using platform file
adapters, and returns one total in bytes, formatted with each platform's byte formatter. It runs
off the main thread and reports results as they come in.

---

## R13. Testing strategy (Constitution V, IX)

**Decision**:

| Layer | Tooling | Covers |
|-------|---------|--------|
| Shared core unit tests | `kotlin.test` + coroutines test, run on JVM and the iOS simulator | Settings defaults and persistence, last-area rule, export writer and schema validity, erase and resume, migration framework, color engine contrast |
| Migration tests | SQLDelight schema verification + fixture databases for every released version | Data survives every migration path without loss (SC-005) |
| Export contract tests | Validate exports against `library-export.schema.json` | FR-020, SC-006 |
| Android UI | Compose UI tests with accessibility checks enabled, screenshot tests (Roborazzi) in light/dark/large font/RTL | User Stories 1–4, FR-014 |
| iOS UI | Swift Testing + XCUITest, `performAccessibilityAudit()`, snapshot tests in light/dark/large text/RTL | User Stories 1–4, FR-014 |
| Network check | A test build with a fake network layer that fails the test on any request when settings are at their defaults | SC-008 |

Tests use fakes for every adapter (file system, clock, image source, diagnostics) so they are
deterministic and need no network (Constitution IX).

---

## R14. Build, CI and code quality

**Decision**:

- **Build**: Gradle (Kotlin DSL, version catalog) for `shared/` and `androidApp/`. The Xcode
  project in `iosApp/` builds the shared XCFramework through a Gradle build phase. **SKIE** is
  used so Kotlin flows, suspend functions and sealed classes appear in Swift as `AsyncSequence`,
  `async` functions and exhaustive enums.
- **CI** (GitHub Actions): a Linux job for shared JVM tests, Android build, lint and UI/screenshot
  tests; a macOS job for shared iOS tests, the iOS build and iOS UI tests. Both are required to
  merge (Constitution merge gates).
- **Static analysis**: detekt + ktlint for Kotlin, SwiftLint + `swift-format` for Swift, Android
  Lint, and Xcode's static analyzer.
- **Dependency injection**: plain constructor injection with one `AppCore` composition root in
  the shared module. No DI framework (Simplicity).
- **Logging**: Kermit (KMP logging) on the device only, with no personal data in messages
  (Constitution X).

---

## R15. Sync backend (not built in this feature)

**Decision**: Out of scope. No server code is written for this feature, and the app makes no
network calls by default.

**Provisional direction** (to be confirmed in the accounts and sync plan): a Kotlin **Ktor**
service with PostgreSQL, sharing the domain models with the app's KMP core and publishing an
OpenAPI schema (Constitution VII). The data model in this feature already uses globally unique
IDs and update timestamps so sync can be added without a breaking migration.
