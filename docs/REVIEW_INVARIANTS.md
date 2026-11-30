# Review invariants

Standing rules the code must keep. The code-reviewer agent checks every change against them, and whoever writes code checks their own change against them before calling it done. They are project rules, not review findings: add one when a new class of defect turns up, and keep each one testable. They put the constitution (`.specify/memory/constitution.md`) into terms of this codebase; where they disagree, the constitution wins and this file is fixed.

Some rules cover code that doesn't exist yet: export and erase (US4), diagnostics (US3), saving from other apps, sync and local folders (later features). Until that code is on the branch you're working on, skip the parts whose paths don't exist yet.

How to check an invariant: list every code path that touches the state it names, then check each one. For the library, that means app startup (`AppCore.start`, `LibraryOpener`, `LibraryMigrator`, `LibraryRepairer`), the platform SQLite drivers, every query caller, the debug menus, `restartCore`, tests' fixture generators, and later capture, export, erase and sync. A path missing from the list is the usual bug.

## The library

1. **A user's library is never deleted or overwritten, except by Erase.** No startup, upgrade, repair or error path removes `library.db` or writes over it. A damaged library is moved byte for byte to `quarantine/` and never modified again; repair and salvage export read a working copy in `cache/work/`. Platform drivers never delete a file they find corrupted (Android's default corruption handler is replaced by `KeepCorruptFilesCallback`). Paths to check: `LibraryOpener`, `QuarantineManager`, `LibraryRepairer`, both driver factories, `restartCore`, and anything new that opens the database.
2. **Upgrades are backed up and all-or-nothing.** Before any migration the library is checkpointed and copied to `backups/library-backup-v{N}.db`. All pending migrations run in one transaction with the version bump; a failure rolls back, keeps the backup and returns `MigrationFailed`. A library newer than the app is left untouched. Backups are deleted only after the next successful launch on the new version.
3. **Every schema change ships with its migration, a fixture and a test.** A change to a `.sq` table adds a numbered `.sqm` migration (SQLDelight verifies it), a fixture database of the previous version in `shared/src/commonTest/resources/fixtures/`, and coverage in the migration-fixture test proving every row survives. The schema version lives only in `library_meta`; drivers never create or migrate tables (`NoOpSchema`).
4. **Every write is validated.** Every insert or update of a content item, note, playlist, playlist entry or engagement event goes through `Validation` first: the same rules for user actions, repair, capture, import and sync. A field rule added to `data-model.md` is added to `Validation` and `ValidationTest` in the same change.
5. **Values from a newer version survive.** Enumerated columns stay plain text with no `CHECK`, and the domain maps unknown values to an `Unknown(raw)` case that is written back unchanged. Unknown setting keys are kept on read, write, export and repair. Readers of the export format ignore unknown fields.
6. **Nothing a user saves is silently dropped.** Duplicates, invalid rows and orphans skipped by repair are counted and reported in the `RecoveryReport`; a save that fails is reported to the user. No path discards user data without telling them.

## Privacy

7. **Nothing leaves the device beyond what Constitution III allows.** By default only crash reports and usage diagnostics go to the diagnostics provider (Constitution III v2.0), plus requests needed for app functionality (Constitution III v2.1: for example an item's picture from its own address, only for items on or near the screen, with no cookies, referrer or identifiers). With both settings off and no such feature in use (for example a library without pictures), the app makes no network request at all, not at startup and not on any screen. Every other kind of collection (product analytics, experiments) stays opt-in. A third-party SDK is included only under Constitution III's third-party service rules: started by the app itself and only for the kinds that are on, automatic initialization and collection off, no advertising features or advertising IDs. The no-network tests (SC-008) must keep passing.
8. **Choices are explicit, and protection fails closed.** Crash reports and usage diagnostics default to on, explained in the Privacy section; every other data-sharing setting defaults to off. Turning a setting (back) on requires the time the user confirmed its disclosure (`consentedAt`); the core refuses an enable without it. A stored value that can't be read counts as off, because it may be a damaged opt-out. Turning a setting off stops collection at once and deletes anything queued.
9. **No personal data in logs or diagnostics.** Log messages and diagnostic events never contain item titles, URLs, note text, local file names or paths, email addresses or account IDs. Log counts, versions, states and error types instead (`coreLog`, `AppModel.log`; Swift interpolations are `.public` only for those). Diagnostic events pass through the scrubber before sending.
10. **Local file locations never leave the device.** `content_item.local_ref` and local file names and paths are never exported, synced, uploaded or logged. Sync and export carry only titles, details, notes and user state for local items. The one exception is the operating system's own backup and phone transfer (invariant 19), which carries the library as a whole.

## Errors

11. **Only named errors are caught.** Code catches the specific errors it can handle: SQLite corruption (`isSqliteCorruption`), a missing table, `ValidationException`, serialization errors, I/O errors. Everything else propagates. A broad `catch (error: Exception)` exists only to rethrow everything but a named condition or to turn a failed migration into its state, with `@Suppress("TooGenericExceptionCaught")` and a comment saying why. No empty `catch`, no discarded `try?` (detekt and SwiftLint enforce both).
12. **Failures are shown, never reported as success.** Every expected failure becomes a state or result the UI shows in plain language with a next step: startup states, export and erase results, failed saves. An unexpected startup error shows the "couldn't start" screen rather than a blank app.

## Structure and parity

13. **Domain logic lives in the shared core.** Rules about the library, settings, navigation, export, erase, sync and colors are written once in `shared/` and tested there. The apps call only the shared-core API (`specs/001-app-core-settings/contracts/shared-core-api.md`) and never open the database, write library files or call a diagnostics SDK directly. The only exception is the debug-only file actions.
14. **Both platforms ship the same behavior.** A user-visible feature, message or setting exists on Android and iOS together, with a UI test on each. A difference is allowed only for a documented platform limit and is noted in the feature's tasks.

## Build variants and secrets

15. **Debug code never reaches a release build.** Test controls, debug menus, simulated states, clock overrides and the sample library live only in Android's `src/debug` (reached from main code only through `BuildVariantHooks`, whose release version does nothing), apart from the sample pictures, which live in `src/samplePictures` (debug and benchmark builds; release builds get the no-op `src/releaseOnly`); and in iOS code under `#if DEBUG` (reached only through `BuildOverrides`). Nothing debug-only goes in `shared/src/commonMain`. The release-build check (T105) must keep passing.
16. **No secrets in the repository.** Sentry DSNs and any other keys come from CI secrets or local untracked config. They never appear in code, config fallbacks, URLs, logs, docs or commit messages.

## Moving to a new phone

19. **The library moves with the phone, and nothing else does.** `library.db` with its `-wal` and `-shm` is included in the platform's backup and phone transfer: Android `dataExtractionRules` (cloud backup and device transfer) and `fullBackupContent` (Android 11 and earlier) include it; on iOS it isn't marked `isExcludedFromBackup`. `cache/` (working copies and temporary exports), `quarantine/`, `backups/`, `downloads/` and `diagnostics/` are excluded on both platforms. Any new directory under the storage root states its backup policy on both platforms in the same change.

## Concurrency

17. **Library work never blocks the UI, and runs in order.** Startup runs off the main thread under a mutex; `start()` is idempotent. On Android, library writes and the reads that depend on them run on the session's single-threaded dispatcher. A core is closed only after its startup has finished (`AppSession.close`, `AppModel.restartCore`).

## Accessibility

18. **Every screen works for everyone.** Every control has a screen-reader label. Text scales to the largest system size without being cut off. Layouts mirror for right-to-left languages, and text and controls meet WCAG 2.1 AA contrast in light and dark. Colors taken from content go through the color engine, which guarantees contrast. Reduce-motion and reduce-transparency are respected.
20. **Pictures come only from the item's own address, with nothing that identifies the user.** The Library loads a picture only from its item's picture address as the core hands it out (following that site's https redirects) (`https`, with `http` upgraded and addresses with credentials dropped; test addresses only through the debug-only `TestPictureAddresses`), only for cards on or near the screen. Requests carry no cookies, referrer, resume validators (`If-Range`) or identifiers, use a neutral user agent and stop at 5 MB actually received. Pictures and their colours live in `cache/images` and `cache/palettes` (excluded from backup, counted by Storage); the picture loader is stopped before the core closes, and before Erase it's stopped and emptied, so no download lands in the cache afterwards (Constitution III v2.1, feature 002 FR-009a, FR-018).
