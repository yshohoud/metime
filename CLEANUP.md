# Cleanup list

Bugs, security issues and stale configuration found while working on something else. Add an
entry instead of fixing it out of scope. Never include secret values.

Format: `- [ ] YYYY-MM-DD – where – what is wrong – why it matters`

## Open

Low findings from the five-axis review of T001–T052 (2026-11-28). Medium-or-higher findings are
tasks T109–T130 in `specs/001-app-core-settings/tasks.md`.

**Core**
- [ ] Integrity check opens the damaged file read-write (WAL checkpointed into it) before quarantine; use a read-only connection or quarantine a copy first. (Deferred: needs read-only open support in the Android and iOS drivers; no rows are lost, the WAL is merged.)
- [x] Quarantine file names could collide and overwrite. (Fixed: unique names.)
- [x] A crash between quarantine moves could leave a stray `-wal` beside a new library. (Fixed: resumable moves; stray side files moved aside.)
- [x] `wal_checkpoint` result ignored before backup. (Fixed: backups copy the side files too.)
- [ ] Migration backup deleted on the launch after a repair, though it may hold skipped rows.
- [x] Phantom rowids in damaged ranges counted as skipped. (Fixed: existence checked through a full index.)
- [x] `nothingRecovered` counted settings rows. (Fixed.)
- [x] Unknown `kind` with only `local_ref` rejected; text limits counted UTF-16 units. (Fixed.)
- [x] Missing `library_meta` with existing tables crashed on create. (Fixed: treated as damaged and repaired.)
- [ ] Library newer than app shows "couldn't be updated" when the user needs to update the app (UI wording; `MigrationFailed` has from > to).
- [x] `close()` not serialized with `start()`; state fields not `@Volatile`; repair ran on `Dispatchers.Default`. (Fixed: fields volatile, one IO library thread, both apps close only after startup and queued work finish.)
- [x] `coreLog.e(error)` in the migrator logged the exception message. (Fixed: type only.)
- [x] Clock moved backwards restored the area. (Fixed: 0 ≤ elapsed < 24 h.)
- [x] Leftover `cache/work` copies were never cleaned up. (Fixed: cleared at startup.)
- [x] Unknown fields inside known setting JSON were dropped on rewrite. (Fixed: merged.)

**Android**
- [ ] `Theme.MeTime` uses the always-dark platform theme: black frames in light mode; use DayNight and a window background.
- [x] Backgrounding hook used the activity lifecycle, not the process lifecycle T042 names. (Fixed.)
- [x] `KeepCorruptFilesCallback` didn't override `onDowngrade`. (Fixed.)
- [x] Debug "Load sample library" replaced the library without a temp-file swap; damage actions on a missing file reported nothing. (Fixed: temp file, errors reported.)
- [x] `DebugMenuTest` asserted "10,000" (locale-dependent). (Fixed.)
- [x] ShellNavigationTest raced the background write with the clock move and didn't restart the core. (Fixed.)
- [x] Debug switches not tied to their row labels; "✓" announced literally. (Fixed: toggleable and selectable rows.)
- [ ] `EmptyState` lacks inset handling under edge-to-edge; banner `safeDrawingPadding` adds bottom insets; full-screen message centering has no effect.
- [x] Unused `kotlinx-serialization-json` in the app; `MeTimeApplication.session` returned a new wrapper per access. (Fixed.)
- [x] Contract code block omitted `AppCore`'s `schema` parameter. (Fixed.)

**iOS**
- [x] Each window's `.task` re-ran `start()`; core not captured once; `restartCore` didn't await the start task. (Fixed with T121.)
- [x] Debug "Load sample library" called `libraryCounts()` on a core that may not be open. (Fixed on both platforms.)
- [x] Debug code logged `error.localizedDescription` as `.public`; failed `-metime-reset` only logged. (Fixed: types only; reset failure stops the run.)
- [x] Debug-menu setters were shadowed by test launch arguments. (Fixed: tests pass only the overrides they need.)
- [ ] Free space uses `NSFileSystemFreeSize` (ignores purgeable space) and fails open; use the important-usage capacity key and log failures.
- [ ] Silent fallback when the App Group container is missing; debug and release share the App Group on device.
- [ ] Check on a device: holding a WAL connection in the App Group container across suspension (0xdead10cc); wrap the background write in a background task.
- [ ] Hand-built plurals and string concatenation; empty string catalog; "N couldn't be recovered" has no noun.
- [x] `DebugMenuUITests` locale-dependent. (Fixed: UI tests pin en_US.)
- [x] iOS `recordBackgrounded` refresh untested. (Fixed: fallback test.)
- [x] `DebugOverrides` should be `@MainActor`. (Fixed.)
- [ ] Low-storage banner cramped at accessibility sizes; first-launch alert check too early; no app icon image or dark launch color yet.

**Build and CI**
- [ ] CI never builds release variants (T105 open); two iOS call sites skip `BuildOverrides`; clock-offset API ships in iosMain (inert).
- [ ] No CI check that the merged Android manifest has no `INTERNET`; SC-008 tests (T075/T076) not written yet.
- [ ] `.gitignore` lacks `sentry.properties`/`.sentryclirc`; workflows have no `permissions: contents: read`.
- [ ] SwiftLint `try?` rule only matches at line start.
- [x] Swift catch-alls in navigation recording didn't say why they only log. (Fixed: comment.)
- [ ] Apostrophes differ between platforms (straight vs curly); no "repair ran out of time" message; no Android accessibility audits yet (iOS contrast audit added with T126).
