# Cleanup list

Bugs, security issues and stale configuration found while working on something else. Add an
entry instead of fixing it out of scope. Never include secret values.

Format: `- [ ] YYYY-MM-DD – where – what is wrong – why it matters`

## Open

- [ ] 2026-12-22 – `androidApp/src/androidTest/.../privacy/NoNetworkTrafficTest.kt` `playlistsSendNothing` – fails on emulator-5554 (API 33), also when run alone: the playlist is created and filled, but its row (`playlist_<id>`) never shows on the Playlists screen within 10 s (line 168). Seen while working on album covers (review M3), which doesn't touch playlists – the no-network guard for playlists (feature 006 T060) isn't running there. It passes on CI's emulator setup (emulator-5556, API 36, 320x640) and failed the same way on the commit before the covers work, so it's that local AVD (isc_pixel_api33), not the code.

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
- [x] Silent fallback when the App Group container is missing; debug and release share the App Group on device. (Fixed in feature 003 T018: a missing container fails startup visibly; debug builds use `group.com.shohoud.metime.debug`, which must be registered for the team before device builds.)
- [ ] Check on a device: holding a WAL connection in the App Group container across suspension (0xdead10cc). Background-time writes now run inside a background task (feature 003 T019, `BackgroundWork`); still open: confirm on a device whether the idle connection's lock alone triggers the kill, and if so close the connection on suspension.
- [ ] Hand-built plurals and string concatenation; empty string catalog; "N couldn't be recovered" has no noun.
- [x] `DebugMenuUITests` locale-dependent. (Fixed: UI tests pin en_US.)
- [x] iOS `recordBackgrounded` refresh untested. (Fixed: fallback test.)
- [x] `DebugOverrides` should be `@MainActor`. (Fixed.)
- [ ] Low-storage banner cramped at accessibility sizes; first-launch alert check too early.
**Build and CI**
- [ ] `OkHttpFeedFetcherTest.aChallengeComesBackForTheCore` fails now and then (seen 2026-12-18, passed on the rerun): after a connection error `OkHttpFeedFetcher` calls `Log.i`, which isn't mocked in JVM unit tests, so the test fails there and hides the real error.
- [ ] CI never builds release variants (T105 open); two iOS call sites skip `BuildOverrides`; clock-offset API ships in iosMain (inert).
- [x] No CI check that the merged Android manifest has no `INTERNET`; SC-008 tests (T075/T076) not written yet. (INTERNET is now needed by opt-in diagnostics; T075/T076 check that nothing is sent by default.)
- [x] `.gitignore` lacks `sentry.properties`/`.sentryclirc`; workflows have no `permissions: contents: read`. (Fixed.)
- [ ] SwiftLint `try?` rule only matches at line start.
- [x] Swift catch-alls in navigation recording didn't say why they only log. (Fixed: comment.)
- [ ] Apostrophes differ between platforms (straight vs curly); no "repair ran out of time" message; no Android accessibility audits yet (iOS contrast audit added with T126).

Low findings from the follow-up review of Phase 8 (2026-11-28). Medium-or-higher findings are tasks
T131–T139.

- [ ] Android `MeTimeRoot` reads `initialArea()` outside the session's job; a storage error there crashes (iOS shows "couldn't start"). Compute it in the start job.
- [ ] `restartCore` catch-alls return errors (Android `Exception`, iOS `Task.detached`); debug toggles discard the result. US4 Erase must await and show it.
- [ ] `AppSession.launch` swallows storage errors by design for navigation writes; save features (FR-026) need a variant that returns the failure.
- [ ] Throwing property getters (`AppCore.settings`, `navigation`) have no `@Throws`; every Swift read is now guarded by `isLibraryOpen` and read before any `Task`, but functions would be safer.
- [x] `LibraryOpener.migrate` leaked the driver if `bringUpToDate` threw. (Fixed.)
- [ ] An unreadable `repair-pending` marker is ignored (now logged), leaving the library in quarantine with no notice to the user.
- [ ] `.id(ObjectIdentifier(model.core))` can repeat after a restart (harmless today); the debug result alert shows in every iPad window.
- [ ] `SimulatedFailureDriverFactory` and the simulation handling in `AppModel.run` ship inert in iOS release builds; T105's symbol check needs an allowlist or a `#if DEBUG` boundary.
- [ ] Restart during a repair shows a blank screen for up to 30 s instead of progress (matters for US4 Erase).
- [ ] Tests weaker than their names: NUL-title test never reaches `insertOrSkip`; the out-of-space test fails at sink open (free-space check and partial-delete untested); progress test no longer covers `AppCore.startupProgress` returning to null; resume test covers only a staging failure; `FixtureFilesTest` opens the committed fixture read-write; Android font-scale test doesn't wait for the shell command or prove the end is reachable; Android `returningToARunningAppAfterADayOpensLibrary` may not really stop the process; repair UI tests assert "Recovered:"/"items" instead of real counts; Android failing-migration test never reaches `create`.
- [ ] Parity: no iOS counterparts for `AppSessionTest`/`RestartCoreTest`; iOS fakes the migration-failure path; T128's Android `bmgr` round trip is a manual check only.

- [ ] Before release: replace the placeholder privacy policy and support links in `design/tokens.json` (example.com) with the real pages.
- [ ] Before release: the published privacy policy must describe the Library's picture requests (each item's picture loaded from its own address, no identifiers; Constitution III v2.1, feature 002 T049).
- [ ] iOS accessibility audit on Settings reports 1–3 contrast failures on unnamed `SwiftUI.AccessibilityNode`s (light and dark, at the top and the end of the list) that it can't attribute to an element. Every text colour on the screen is set to an AA-safe value (`readableSecondary`, `readableDestructive`, label-coloured headers), and named elements pass. `AccessibilityAuditUITests` skips element-less contrast issues on Settings only; find the nodes (for example by removing rows one at a time) and drop the skip.
- [ ] iOS CI flakes seen on PR #17 (2026-12-04/05), none caused by its change: (1) on the iPad simulator `AccessibilityAuditUITests.testEveryAreaPassesTheAudit` times out twice in a row ("Timed out while running accessibility audit"; `AppLauncher.auditRetryingTimeouts` retries), in 2 of 4 runs; (2) once on iPhone, `testTheViewersPassTheAudit` reported low contrast on the YouTube notice's heading in dark mode, passing in the other runs (probably audited mid-presentation; wait for the notice to settle or confirm the colour); (3) once, a UI test's app launch timed out on iPhone. The iPad audit timeout now also hits `DeleteItemUITests` and failed 3 of 5 runs: consider auditing fewer screens per test on iPad, or a longer audit timeout. Recurred 3 runs in a row on PR #51 (2026-12-12): the xcresult showed `kAXErrorServerNotFound`, after which every audit in that launch timed out. `testEveryAreaPassesTheAudit` is now one test per area, each on fresh launches, so a stall costs one area and Xcode's retry reruns just that one; close this once iPad CI passes reliably. Fixed on the same PR: `PicturesTests` server starting without a port; Android `DeleteItemTest.twoDeletesUndoSeparately` scrolling before the list redrew.

Low findings from the Phase 10 review (T157):

- [ ] Before release, check a captured iOS transaction envelope for `device_app_hash` and device IDs. Sentry Cocoa may not run `beforeSend` on transactions.
- [ ] The usage-diagnostics disclosure promises "errors the app recovered from", but nothing calls `captureException` yet. Add a bridge call for handled errors, or reword.
- [ ] Sentry's licence file (scripts/fetch-sentry.sh) is downloaded without a checksum, and the stamp skips re-verifying the zip.
- [ ] Android: ~~`LinkRow` crashes when no browser is installed~~ (fixed in feature 004: links go through `Browsers`, which says so). `rememberReduceMotion` is read once. `storageFinal` is unused.
- [ ] Give the benchmark build an `applicationIdSuffix` so it can't overwrite a real install. Add a baseline-profile generator.
- [ ] StorageUsageService: guard `fs.list` against folders deleted mid-count.
- [ ] Export reads aren't in one transaction: a slow collector could see a library that changes mid-export.
- [ ] Swift catch-alls that only log (SettingsModel, AppModel, SentryBridge, AboutView). `LibraryOpener.prepareFolders` still has a broad catch.
- [ ] The iOS `erase-pending` marker at the storage root isn't excluded from backup.
- [ ] `EmojiCompatInitializer` may ask Play services to download a font. Check SC-008 on a device without the emoji font.
- [ ] Android screenshots don't cover the new dialogs (disclosure, export, erase, licences).
- [ ] App-hang events on iOS are dropped when only crash reports are on: classify by the `AppHang` mechanism.
- [ ] The iOS launch-performance test has no committed baseline, so it can't fail on time.
- [ ] iPad audit: an element-less system UILabel (probably in the sidebar) is reported as not supporting Dynamic Type. `AccessibilityAuditUITests` skips element-less Dynamic Type issues; identify the label and drop the skip.
- [ ] iOS audit: the Dynamic Type check is skipped on iPad. CI's iPad Pro 13" simulator flagged every SwiftUI text style on Library in dark mode only, and later the Undo button in `DeleteItemUITests`, which skips it on iPad too. Re-enable both on iPad once a run passes reliably.

### Feature 002 batch 1 review (lows)

- [ ] `LibraryFeed.pagesThrough` reads every item above the anchor (≈8,000 rows when scrolled deep) on each change. Prefer a window (`pageBefore` + `pageAfter`) in the apps, or cap it; time it in the 10k benchmark (T038).
- [ ] `LibraryFeed.changes` never completes when the library closes (erase, restart): collectors must re-read `core.libraryFeed` after each start (contract says so). Consider completing the flow on close.
- [ ] `CardColors.known` checks the disk on every miss (no negative memo) and a memory hit doesn't refresh recency; leftover `.tmp` files after a crash are only removed by Erase.
- [x] `scripts/convert-illustrations.py` never removes outputs for renamed or deleted icons. (Fixed 2026-12-10 with the brand logos: it removes outputs whose source is gone.)
- [x] Once capture exists, reject private, link-local and `.local` picture hosts in release (LAN requests; iOS Local Network prompt). (Fixed in feature 005 T074: the core hands out only public picture addresses, feed artwork included, and both loaders refuse every hop to anything else.)
- [ ] iOS audit (intermittent, local and CI since 2026-11-29): "Settings (end)" fails contrast on the Erase row's explanation ("Delete your library and settings from this device."), light and dark. Fails the same on the commit before feature 002's UI (checked 2026-11-29); CI passed. Same colours as the Export row, which passes, and it passes on some runs: likely the row still coasting under a bar's soft edge. The logged frames (CI, 2026-12-03) showed the row partly above the screen, under the status bar above the navigation bar; `isUnderBars` now covers that strip. Close after a few green CI runs.

### Feature 002 batch 2 review (lows)

- [ ] Android `GridCells.Adaptive(320.dp)` has no 480 dp maximum: a 600–639 dp window gets one card over 600 dp wide (R4). Decide in the US3 design pass (T047).
- [ ] The Android benchmark build bundles the sample pictures but has no `SamplePictureFetcher` (debug only), so T038's scroll numbers would be measured without pictures; give the benchmark variant the fetcher and test-picture rule.
- [ ] iOS sends `Accept-Language` with picture requests (URLSession adds it); Android doesn't. Consider overriding it to a neutral value.
- [ ] iOS scroll cost (T038): `PixelSample` draws and sets 16k `KotlinIntArray` values on the main actor per new picture; `CardText.label` builds a `DateComponentsFormatter` and the source-name dictionary per body; `loadMore` searches `items` by id (bridged strings) on every card appearance; a deep `reload` bridges thousands of items on the main actor.
- [ ] iOS `LibraryFeedModel`: a change between a read finishing and `watchChanges` subscribing is missed (the flow drops its first emission). Subscribe first, or reload once after subscribing.
- [ ] iOS load errors leave a blank Library (logged only): fixed by T037 (banner and screen with Try again), which must land before this branch merges. Same on Android (LoadResult.Error is shown as nothing until T037).

### Feature 002 batch 3 review (lows)

- [ ] Tests not yet written: removing the first visible item keeps the place on its neighbours (T030/T031 listed it); loading more resumes after Try again on the banner; a label changes as the clock ticks; the iOS shared-model reload keeps another window's place (needs a fake feed or a two-window UI test).
- [ ] The "later" read-failure simulation fails different reads on each platform (Android: any non-first load, including reloads; iOS: only "load more"). Pass the load kind and match it the same way.
- [ ] Load-error banner: shifts the cards down when it appears (overlay or a full-span first item would not); on Android a persistent append error makes it flicker on each reload; iOS shows a blank moment on Try again from the error screen. Settle in the US3 design pass.
- [ ] iOS `LibraryFeedModel.windowTops` keeps a closed window's last position, so reloads may read deeper than needed until the session ends.

### Feature 002 final reviews (lows)

- [ ] Android ships the test-only `PictureShownKey` semantics property in release (iOS keeps its marker under `#if DEBUG`). Move it behind a `BuildVariantHooks` modifier, then add "PictureShown" to the release dex markers.
- [ ] iOS keeps watching `changes` while the app is in the background and doesn't reload on returning (Android stops on STOP and reloads on START). Harmless until another process writes (capture from the share extension); fix before then. Also one watcher per model instead of one per window.
- [ ] Android reloads on every return to STARTED, including configuration changes (rotation, window resize); skip it when nothing changed while stopped (a dirty flag).
- [ ] `CardColors.learn` takes its erase generation when called, not when the picture arrived: a picture finishing just before erase can still write one palette file. Pass a token taken at load time.
- [ ] Android animates five colours per card (`animateColorAsState` ×5); one 0→1 animation with `lerp`, or animating only when the source changes, would be cheaper while scrolling (T038).
- [x] Picture requests follow https redirects to other hosts (both platforms); the policy text now says so. Consider refusing cross-host redirects. (Feature 005 T074: redirects stay allowed to other public https hosts, since picture CDNs depend on them, but never to http or the user's own network.)
- [ ] `LibraryAccessibilityTest` runs the Android checks in light mode only (iOS runs light and dark).
- [x] The "playable" rule (available video, episode or media file) is written in both apps' `CardText` with no test; move it into the shared core or add a table test on each platform. (Fixed in feature 005 T022: `FeedItem.playable` in the core, with a table test.)
- [ ] The Library accessibility audit is skipped on iPad (the simulator's audit misreads the three-column lazy grid: off-screen frames, white-on-black badges failing contrast (likely the badge false positive below), titles flagged clipped). Check the iPad Library by hand with Accessibility Inspector and VoiceOver on a real iPad, and re-enable it when the audit is reliable.

- [ ] iOS audits skip contrast on card badges (`card_badge`, `AppLauncher.isCardBadge`): the audit intermittently reports the white duration text "nearly passed", judging it against the picture at the scrim's rounded corners (white on 70 % black is at least 8:1 over any picture; seen on CI and locally, 2026-12-04). Drop the skip when the audit stops misreading it; with it, the iPad Library audit may be worth re-enabling.
- [ ] iOS launch timing (T104, SC-001) is skipped on CI (`AppLauncher.isCI`): no `.xcbaseline` is committed for CI's simulators, and XCTest intermittently collected no metric for one iteration (iPhone and iPad, 2026-12-04). It runs locally and on devices only. To check it in CI, commit a per-device baseline or run it on a device farm.

### Feature 003 batch 1 review (lows)

- [ ] Debug builds now have their own bundle id and App Group (`com.shohoud.metime.debug`, feature 003): a debug install made before this change keeps its library in the old `group.com.shohoud.metime` container. Developers who need it can move `metime/` across once by hand; no user data is affected (no store or TestFlight release yet).
- [ ] The release check (`scripts/check-release-ios.sh`) scans only `MeTime.app/MeTime`; add `PlugIns/MeTimeShare.appex/MeTimeShare` once the extension links the core (feature 003 T056), and give the extension its own `PrivacyInfo.xcprivacy` (the core uses the disk-space API).
- [x] `ContentItem.identityKey` defaults to `url`, so `item.copy(url = …)` leaves the key stale; make it required or derive it only in capture.
- [ ] `content_item_local_ref_unique` still covers deleted items: re-adding a deleted local file will collide once local folders arrive (the URL index had the same problem, fixed by `content_item_identity_live`).
- [ ] `DataSafetyTest` / `FollowUpSafetyTest` damage the last pages; assert the integrity check really fails before startup, in case those pages are free after a table rebuild.
- [x] `MigrationFixturesTest` and `FixtureFilesTest` open committed fixtures read-write in WAL mode (pre-existing); copy them first so a crash can't leave `-wal`/`-shm` files in `resources/`. (Fixed in feature 005 T006: both tests read copies.)
- [ ] `BusyTimeoutTest` checks the setting, not two writers colliding; SQLiter's default was 5 s, now 2 s on iOS (intended: a share waits at most 0.7 s anyway).
- [ ] `AppGroupTests` checks the missing-container driver directly, not `AppModel.makeCore`'s path to the "couldn't start" screen; inject the storage-root lookup to test it end to end.

### Feature 003 batch 2 review (lows and deferred)

- [ ] Capture transactions begin DEFERRED (SQLDelight's default); a write that loses a race to the Share Extension gets SQLITE_BUSY and the share waits for the next drain. `BEGIN IMMEDIATE` would avoid the retry.
- [ ] `CaptureCore.close()` / `AppCore.close()` can close the connection while a timed-out apply is still running on the library thread; close on the library dispatcher, and cancel `CaptureService.scope`.
- [ ] ShareParser: `otherScheme` and `trimLink` are quadratic on huge share text (cap the text before matching); IDN hosts (`https://bücher.de`) are rejected as malformed.
- [ ] LookupPlannerTest checks the X token's format only, not recorded examples; CaptureDurabilityTest injects only SQLITE_FULL (no file-operation failures, no second connection).
- [ ] X syndication requests send `lang=en`; the contract says the device language.
- [ ] Kotlin/Native vs JVM: `encodeToByteArray` handles lone surrogates differently (affects `LookupPlanner.encode`).
- [ ] Inbox: no directory fsync after the rename; entry text is cut with `take()` (can split a surrogate pair). Check Android's WAL `synchronous` level.
- [ ] Lookup fetchers don't fall back to `http` when a site has no https (contracts/details-lookup.md); the iOS fetcher checks private address literals but doesn't resolve names (Android's does).

- [ ] A share failing a constraint check on every drain is retried forever without counting toward being set aside; count it with `recordFailure` while keeping it retryable.
- [ ] Kept-picture decoding (`cardJpeg`, up to 5 MB) runs inside a transaction on the library thread; decode on `Dispatchers.Default` first, as page parsing now does.
- [ ] `isSqliteBusy` matches message text; confirm SQLiter's wording for BUSY_SNAPSHOT on iOS.

## Feature 003 batch 3 review (lows)

- [ ] iOS: after a background wake, the kept picture isn't downloaded in the background session; it's queued and fetched when the app next runs a lookup.
- [ ] iOS: the extension's background download has a 60 s resource limit, not the contract's 10 s (a background session needs longer to be scheduled); document as a platform limit or shorten.
- [ ] `keepShownPicture` marks an item as requested before the bytes are handed over, so a card shown before the library opens or the cache has the bytes isn't retried that session (both platforms).
- [ ] Library cards check the kept picture file's existence on the main thread for every card (Android `rememberCardPicture`, iOS `CardPictureSource.init`).
- [ ] iOS debug `NetworkRecorder` counts kept pictures loaded as `file://` URLs through the picture session; ignore non-network schemes.
- [ ] Android `DetailsLookupWorker` returns `Result.retry()` forever when the library can't open (for example `MigrationFailed`).
- [ ] The inbox write isn't under the library lock, so a share written while Erase deletes `inbox/` can be confirmed and then deleted (rare: Erase is in-app).
- [ ] Android sends `Accept-Encoding: identity`, which contracts/details-lookup.md's header list doesn't include; add it to the contract or drop it.
- [ ] iOS `ShareModel` reads the host app's preview picture but not its `LPLinkMetadata` title (T060, contracts/share-entry.md).
- [ ] Android: a connection lost mid-run counts `NETWORK` failures as attempts (iOS hands them back with `skippedOffline`).
- [ ] Tests: Android `aShareAsksOnlyItsOwnSite` sees only MockWebServer (add a `TrafficStats` or planned-hosts check); iOS `testAShareAsksOnlyItsOwnSite` accepts an empty host list; `DetailsLookupRunnerTests` lacks `BackgroundLookups.response`'s size and type rejection and the system preview hand-off.

- [ ] Android: opening ShareActivity triggers the process `onStart` inbox drain; if the drain applies the new share first, a repeat share is reported "Saved to MeTime" instead of "Item was already in MeTime". Keep the original outcome per entry, or skip the drain while a capture is in flight.
- [ ] iOS extension: `finishSaving` caps the wait at 2 s; past that the extension can still hold the library lock when suspended (0xdead10cc). The share is safe in the inbox; documented trade-off.
- [ ] iOS `DetailsLookupRunner.runDue`: when `complete` throws (a storage error), the rest of the batch stays leased with an attempt counted; hand them back as on the offline path.
- [ ] iOS: a `BGAppRefreshTask` on a cold launch can run before the first path update and do nothing; the run then comes from the connection monitor instead. Wait briefly for the first update in the refresh task.

## Feature 003 batch 4 review (lows)

- [ ] Test gap: nothing checks that Android `DetailsLookupWorker.runChain` hands back the step in flight and the rest of the batch when the worker is stopped mid-run (a `TestListenableWorkerBuilder` worker stopped during a blocking fetch, then every row back at `attempts == 0`).
- [ ] Test gap: iOS `BackgroundLookups.didCompleteWithError` (offline codes, and `.timedOut` while the monitor says offline) has no app-side test; only the core hand-back is tested.
- [ ] `OfflineShareTest` uses `cmd connectivity airplane-mode` (Android 11+); CI devices must be API 30 or later.

## Feature 003 batch 5 review (lows)

- [ ] iPad: two windows each showing the set-aside notice, both dismissed, can together acknowledge a share set aside in between (their counts add up before the clamp). Record which entries were shown instead of a count.

## Feature 003 batch 6 review (lows)

- [ ] A wrapper whose target isn't percent-encoded (`l.facebook.com/l.php?u=https://a.com/x?a=1&b=2`) loses the target's later parameters, because the outer query is split first. Real wrappers encode their target.
- [ ] `lastShared` (debug "Last capture") scans `content_item` with no index on `shared_from_basis`; fine for a debug menu.
- [ ] Android: sharing many times while offline appends one waiting lookup run per share (cheap, but WorkManager keeps them all until the connection returns).

## Feature 003 batch 7 review (lows)

- [ ] The identity backfill skips items marked as deleted, so one restored later (US6 undo) keeps its plain-link identity; recompute the identity on restore (US6, T091–T100).
- [ ] No test of an extension merge (`CaptureCore.completeLookup`) racing an app merge; the unique live-identity index prevents duplicates, but it isn't exercised across two processes.
- [ ] `DuplicateMerge.combine` validates the whole kept item; an older item breaking a newer rule elsewhere blocks the merge (the short link's lookup retries, then gives up; both items stay). Validate only the fields the merge changes, as the repeat-share bump does.

## Feature 003 batch 8 (US6)

- [ ] Salvage export ("Export what can be read") reads a fixed v1-compatible column list, so a salvaged v2 library lists items marked as deleted under `items` instead of `deletedItemHistory`. Read `deleted_at` when the column exists.
- [x] Android delete UI: an unexpected exception in `rememberDelete`/`offerUndo` (for example the core closed by a restart mid-offer) isn't caught and would crash from the Library's coroutine scope; only named failures become messages. (Fixed in feature 004: a library closed meanwhile is a failure message, for Mark as finished too.)
- [ ] Android: leaving the Library area ends the Undo offer (its scope is cancelled; the delete stays). iOS keeps the capsule while the Library view is alive. Check both feel the same in the app matrix (T101).
- [ ] Deleted-item export history runs one events query per deleted item; a joined page query would keep very large exports linear.

## Feature 003 final review (T108, lows)

- [ ] iOS: after waiting 5 s for the Share Extension's shared lock, the app goes ahead; if it then repairs, it can move `library.db` to `quarantine/` while a suspended extension still has it open, and a write the extension makes on resuming would land in the quarantined copy. When the lock wasn't acquired, skip repair and quarantine for that start.
- [ ] A capture that throws an unexpected (non-storage) error after the inbox write says "Not saved", though the share stays in the inbox and is applied later. Say it will be tried again instead.

## Found during feature 004

- [x] 2026-12-01 – iosApp/MeTimeUITests/AppLauncher.swift `openDebugMenu` – the iOS no-network UI tests (`NoNetworkUITests`, e.g. `testTheSampleLibrarysPicturesSendNothing`) can't open the debug menu ("debug_network_requests" never appears); fails the same on `main` with Xcode 26 / iPhone 17 – the no-network guard (SC-008, invariant 7) isn't running on iOS, so a regression that sends data wouldn't be caught. (Fixed 2026-12-03: the Privacy check rows were off screen; the section is first now, PR #15.)
- [ ] 2026-12-02 – feature 004 viewers – the embed viewer's cookie store is chosen by `page.notice != null` (both apps); make it an explicit `EmbedPage` field so a future source can't get the wrong one (batch 4 review L2).
- [x] 2026-12-02 – Android `EmbedWebView` – the Facebook post viewer keeps DOM storage and HTTP cache in the shared WebView profile between openings (cookies are off); iOS keeps nothing. Use a separate androidx.webkit profile, or clear Facebook origins on close (batch 4 review L3). (Fixed 2026-12-03: a throwaway WebView profile, deleted on close and on Erase.)
- [x] 2026-12-02 – spec 004 FR-042 – a Facebook video or reel watched in the post viewer never becomes in progress (no playback events; kind is video). Decide whether it counts like a post (batch 4 review L4). (Fixed 2026-12-03: it counts like a post, ten seconds on screen.)
- [ ] 2026-12-02 – feature 004 tests – Android's viewer accessibility check opens only a YouTube item; no iOS snapshot of the post help; no iOS test of a link in a post opening MeTime's browser; no test that the Facebook frame's messages are ignored (batch 4 review L6).
- [ ] 2026-12-02 – `AccessibilityAuditUITests` – issues inside the player's frame are skipped by frame; narrow it to web-content descendants of the player (batch 4 review L7).
- [ ] 2026-12-02 – `FacebookProfile` – the plugin address asks for `width=500`; check on a phone whether Facebook clips its layout, and drop it or pass the viewer's width (batch 4 review L12).
- [x] 2026-12-02 – Android viewer – MeTime's browser opened from the post viewer counts its time only when the browser reports the tab shown and hidden; without those reports the viewer's time runs on while the tab is open, and locking the screen there isn't seen. (Fixed 2026-12-03: the viewer's stop counts as hidden until the tab reports.)

- [x] 2026-12-02 – iOS `EmbedViewer` – brought to Android's top-row layout (fixed 2026-12-02; on a narrow screen the two "Open in" choices share a menu, so no button is cut off). Android's row scrolls sideways instead: consider the same menu there.
- [ ] 2026-12-02 – Android viewer – the instrumented tests (`FacebookViewerTest`, `YouTubeViewerTest`) weren't rerun after the top-row layout change and the web view size fix (the emulator wouldn't start); run them, and add a check that the player's frame has a real height.
- [x] 2026-12-02 – iOS Library – the accessibility audit's "every area" check reports the share tip ("Tip: To keep MeTime at the front of the share list…") as nearly passing contrast in light mode (feature 003); not touched by feature 004. (Fixed 2026-12-03: primary text, PR #15.)
- [x] 2026-12-03 – `scripts/fetch-sentry.sh` – Sentry Cocoa 9.34.0's xcframework is signed with a revoked certificate (`CSSMERR_TP_CERT_REVOKED`), so device builds failed; pinned 9.36.0 (checksum from its Package.swift, signature verified). Run the iOS tests and CI on 9.36.0 before merging.

Low findings from the code review of PR #14 (2026-12-03); the medium-or-higher ones were fixed in the PR.

- [ ] 2026-12-03 – core `ViewingSession` – Mark as finished from the card's menu while a session plays is undone at the next save (`mayRestart`); viewers are modal today, so it can't happen yet.
- [ ] 2026-12-03 – core `SessionWrites.finish` – a second "finished" event when the item is already Finished (marked during the credits, then played to the end).
- [ ] 2026-12-03 – core `ViewingSession.markFinished` – sets `playingThroughFinish` while paused, so the next play isn't counted as a replay.
- [ ] 2026-12-03 – core `DetailsParser` `embedLink` – `<a\b([^>]*)>` is quadratic on `<a <a <a…` (invariant 21); use `HtmlScanner.tags`.
- [ ] 2026-12-03 – core `AppCore`/`ItemOpener.closeAll` – runs off the library dispatcher while a queued close may use `sessions`.
- [ ] 2026-12-03 – core `OpenModel.claims` – `https://evil.com\@youtube.com/` counts as YouTube's page (browsers read `\` as `/`); cut the host at `\` too.
- [ ] 2026-12-03 – core `PlayerDataExpiry` – also clears a length that came from the lookup, so the card loses it.
- [ ] 2026-12-03 – embed pages – iOS `createWebViewWith` hands on any scheme without the link/gesture check; a main-frame navigation to the base address loads it from the network (both apps); Facebook's frame allows picture-in-picture (FR-024); contracts/embed-bridge.md still names `onCreateWindow` and omits Spotify's cookies and `'unsafe-eval'`; SpotifyProfileTest checks the bare CSP, not the YouTube and Facebook pages.
- [ ] 2026-12-03 – Spotify viewer – the page now sends no referrer (FR-051); check on a phone that Spotify's player still loads.
- [ ] 2026-12-03 – Android viewer/Library – rotating during an open shows a false error; unhandled config changes (font weight, keyboard…) reload the page from the opening place and autoplay; `markFailed` isn't reset after a later success (iOS too); CantShow and `markFailed` text isn't announced by TalkBack; banners above the grid sit under the status bar; `viewer_the_source` string unused; `current` can stay set in split screen so taps do nothing.
- [ ] 2026-12-03 – iOS viewer – `UIApplication.open` failures are silent; `ExternalApps` compares the scheme case-sensitively; `.notFound` and a failed notice save say nothing; taps before the coordinator exists do nothing; the top row at AX5 is unverified; Erase clears website data before it knows the erase succeeded.

## iOS CI test fixes (PR #15 review, lows)

- [ ] iOS shortens a deleted item's title to 40 characters in the Undo capsule (so nothing is clipped at large text sizes); Android's snackbar shows the full title. Match them (invariant 14).
- [ ] Invariant 15 says iOS debug code is reached only through `BuildOverrides`, but the Share Extension (no `BuildOverrides`) reaches `#if DEBUG` accessors in `iosApp/Shared` directly (`LookupHTTP.allowsLocalAddresses`, `ShareModel.testAddresses`). Reword the invariant, and share one local-server matcher between `DebugTestPictures` and `LocalTestAddresses`.

## Main CI flake fixes (review lows)

- FR-004/FR-012 Library position tests (`LibraryScreenTest`, `LibraryAfterShareTest`) only check
  which card is on top, so a move of less than one card would pass. Record the top card's
  `positionInRoot.y` before the change and assert it is unchanged afterwards.

## iOS dropped tab taps (review lows)

- `AppLauncher.open`'s iPad floating-bar branch (`app.buttons[area]`) taps once with no retry. Give it
  the same wait-then-retap if iPad CI shows the tab bar dropping a tap there.

## iPad audit timeouts (review lows)

- Audit retries after a timeout are recorded only in the result bundle, which CI uploads only on
  failure, so a rise in iPad timeouts goes unseen on green runs. Upload the iPad bundle always, or
  count the retries in a step.
- The iOS job has no `timeout-minutes`, so a stuck simulator runs to GitHub's 6-hour default.

## Feature 005 US1 review (lows not fixed in the stage)

- [ ] iOS full player scrubber: check VoiceOver's adjust gesture calls `onEditingChanged`; if not, add an `accessibilityAdjustableAction` that seeks directly (FullPlayerSheet).
- [ ] iOS pull to refresh on a show's screen can end at once: the status flow first replays the last `Done` before `refresh` sets Checking (ShowView `waitForCheck`).
- [ ] iOS on iPad with two windows, one going to the background stops feed checks for the other (ShellView scene phase is per window).
- [ ] iOS ShowView `reload` and `loadMore` can overlap and duplicate rows or leave a stale `nextOffset`.
- [ ] Core: the test feed hook (`FeedUrls.testAddresses`) is process-wide, not per core; it's limited to loopback hosts and never set in release.
- [ ] Core: Digest answers compare the host only, not the port, with the stored credentials' host.

## Feature 005 stage 1 review (lows not fixed in stage 1)

- [ ] Contract F2 caps an HTML page at 2 MB, but an add probe always asks for up to 20 MB (`FeedChecks.probeFetch`). Let the fetcher stop at 2 MB once `Content-Type` is `text/html`, or carry a page cap in `FeedFetch`.
- [ ] `FeedFetcher` splits `WWW-Authenticate` on newlines, but `HTTPURLResponse` joins repeated headers with `", "` and Digest challenges contain commas. Parse challenges properly with the sign-in work (US2, `AuthChallenge`).
- [ ] Declared encodings other than UTF-8, UTF-16, Latin-1 and windows-1252 (windows-1251, Shift_JIS, …) fall back to UTF-8 and give mojibake (`FeedText.decode`).
- [ ] `FeedChecks.applyFeed` reports `GONE` for a show deleted in the app while it was being checked; the UI may word that as "feed gone". Give it its own outcome or drop the answer silently.
- [ ] Until sign-in lands (US2), credentials typed with an address are never sent, so a private feed answers `SIGN_IN_FAILED`; the message should say sign-in isn't supported yet.
- [ ] Contract feed-fetch.md names an "invariant 23 (new)" that `docs/REVIEW_INVARIANTS.md` doesn't have yet (Phase 8 docs).
- [ ] Salvage export (`SalvageSource`) leaves shows and episodes out, as the regular export did before T030.

## Feature 005 US2 review (lows not fixed in the stage)

- `KeychainCredentialStore`: no test maps each `KeychainStatus.UNAVAILABLE` to `CredentialStoreUnavailable` (put/get/remove/removeAll); add one with a fake `KeychainAccess`.
- Erase: if the Keychain can't be emptied, `eraseAll` still reports Completed (the marker retries at the next start). Report it, or document the retry.
- The player reads the Keychain itself (`AudioPlayerController.signIn(for:)`), on the main actor, not through the core's `CredentialStore`. Consider a core call.
- Keychain items survive an uninstall; consider `removeAll` when a fresh, empty library is created.
- `OpenCoordinator.takeSignIn` changes state inside the destination's view builder; carry the intent in the navigation value instead (`ShowRoute { id, signIn }`).
- The sign-in banner appearing after a refresh isn't announced to VoiceOver; "Show settings" reads like a verb.
- `ShowView` reloads the whole loaded episode list on every finished check; reloading the show alone would do.
- UI test gaps: a redirect to another host for a private episode file (no credentials there), Digest playback.
- `SignInSheet` and `ShowView.removeSignIn` use a bare `catch` (logs the type and shows a message, as the rest of the file).
- AirPlay: a private video's address is fetched by the receiver without credentials (401). Turn off external playback while signed in, or document it.
- "Change sign-in…" doesn't fill in the username.

## Feature 005 US5 review (lows not fixed in the stage)

- The card's VoiceOver actions and its long-press menu list the same items in different orders (older than US5).
- "Follow blog or podcast" is still offered after the show is followed; a second tap opens the show (`alreadyThere`). Offer "Open show" instead.
- `FeedItem.followableFeed` isn't gated on `supportsShows`: gate it when Android gets the menu (US6).
- Export of a show still waiting for Apple's lookup writes the Apple page as `feedUrl` with type `pending`; export `pendingLookup`, or leave `feedUrl` empty while it waits.
- A share whose Apple id was already resolved is saved as a new pending show first and merged on its first check; recording the Apple id on the show would make it "Already saved" at once.

## Feature 005 US4 review (lows not fixed in the stage)

- Credentials are scoped by host only in `StoredCredentials`, `AuthChallenge.answer` and `FeedFetcher.sameHost`, while adding a show and a feed's move compare origins (host and port). Store and compare an origin everywhere.
- "Offline makes no request" lives in the iOS `FeedCheckRunner` and has no unit test there.

## Feature 005 US3 review (lows not fixed in the stage)

- spec FR-050 says a file-less episode with a web page opens in the reader; the edge case, T051 and the code open the page in the in-app browser. Reword FR-050.
- A blog (typed so by its newest 20 items) whose older post has an audio file: the post opens in the reader and its file can't be played.
- `ReadingSession` mirrors feature 004's rules instead of extending `ViewingSession` (research R8, contracts/shows-api.md say otherwise; update them). It isn't abandoned by `AppCore.close()`; it relies on the episode lookup.
- Reading time is recorded at close only (as feature 004): lost if iOS ends the app in the background.
- The script canary UI test exercises the sanitiser; a unit test should load script into `ReaderWebView` directly and check it never runs.
- The reader uses `Date.now`, not the core's clock (debug clock overrides don't move it).
- The summary banner is cramped at accessibility text sizes; use `ViewThatFits`.
- `InAppBrowserPresenter` drops feature 004's share-sheet actions ("Open in <app>").
- ReaderTemplate colours are hand-picked, not generated from tokens; Android needs its own text size rule (US6).

## Feature 005 US6 review (Android; lows not fixed in the stage)

- The media notification shows no artwork: Media3's own loader would fetch it outside the picture rules, so it's left unset. Load it through the session's picture loader (or the kept show picture) and pass `artworkData`.
- The exported `PlaybackService` accepts every media controller (Media3's default): any installed app can read the current episode and show title. Usual for media apps; consider limiting what untrusted controllers see.
- Digest sign-in with a non-ASCII username can't be sent (its header would carry raw UTF-8): the request goes without it and reads as "Sign-in failed". Use `username*` (RFC 7616 §3.4.4) in `AuthChallenge`.
- The core stores a feed's ETag and Last-Modified as sent; the Android fetcher drops values OkHttp can't send. Store only visible ASCII in the core so both apps behave the same.
- A rotation re-asks the core for a check (`showOpened`) and closes the reader (its reading is recorded); the show screen and the add sheet aren't restored after the process is killed. Keep them in saved state.
- "Already in your Library" isn't said when an add finds the show is there; its screen just opens (iOS the same; the spec's edge case says MeTime says so).
- ShowsAccessibilityTest doesn't cover the sign-in dialog or the reader, and ShowsScreenshotTest covers cards and episode rows only, not the show screen, add sheet, sign-in, reader or players (T092/T093 list them).
- `ShowsTest.newEpisodesComeInOnRefreshAndAFailedCheckIsSaid`: the second pull can come while the first refresh is still on and be ignored; wait for the refresh to end.

## Feature 005 phase review, T076 (lows not fixed in the stage)

- iOS, iPad with two MeTime windows: the video cover and the player's alert show in every window (one `AVPlayer`, two `AVPlayerViewController`s). Present them only in the window where playback started.
- Core `FeedChecks.pick()`: a loop cancelled during the `fetchInfo` read drops the queued show, which stays "Checking" until asked again. Take it off the queue only after the read, or restore it in a `finally`.
- iOS `FeedCheckRunner` loop catches every `NSError` (invariant 11): justify it in the comment or name the core's exception types.
- iOS player artwork (`NowPlayingInfo`, `MiniPlayer`, `FullPlayerSheet`) uses the remote picture, not the kept one in `pictures/` (invariant 20): pass the kept path through `PlayPlanStream`.
- iOS full player has no "Show notes" (T036 lists them); they're on the episode row only.
- iOS add sheet: after choosing one of several feeds that then asks for a sign-in, "Add" adds the page address again instead of the chosen feed.
- iOS `FeedFetcher`: Apple's lookup (F3) uses a 10 s idle timeout, not the 10 s overall limit the contract states.
- iOS `FeedFetcher.sameHost` with an IPv6 literal: Swift's host has no brackets, the core's origin may; it fails closed (no credentials sent).
- iOS Keychain sign-ins survive deleting the app; remove them on a fresh install with no library.
- iOS `ShowView` opens the in-app browser with no anchor: on iPad it may appear in another window. `LibraryView` takes the sign-in flag inside the `navigationDestination` builder, which SwiftUI may run twice; pass it in the destination value.
- iOS reader: in-page `#anchor` links do nothing (every navigation but `about:blank` is cancelled).
- iOS player: an interruption that never ends leaves `isPlaying` true while silent; a failed stream doesn't deactivate the audio session, so other apps' audio isn't told to resume.
- Core: a signed-in shared show that turns out to be a repeat leaves its credentials behind (`mergeRepeat`); forget or move them.
- Core: a cross-origin move forgets the credentials before `moveTo` may still refuse the address; forget them only once the move happened.
- Core: a sign-in retry re-armed after `FeedChecks.reset()` can send one authorized request after Erase starts; check a reset generation before re-arming.
- Core `FeedChecks.complete` catches every `IllegalStateException` as "library closed", hiding bugs as network failures; narrow it.
- Core: after an `itunes:new-feed-url` move the old server's ETag and Last-Modified are stored for the new address (costs one full read).
- Core: `MAX_ITEMS` keeps the first 5,000 items in document order; an oldest-first feed with more loses its newest. Keep the newest by date.
- Core: `ShowType.from` maps a newer version's type to PENDING and the next merge overwrites it (invariant 5); note it in data-model.md.

## Feature 005 final Android review, T099 (lows not fixed in the stage)

- `EpisodePlayer.stop()` doesn't cancel an episode still starting, and `closeAndWait` calls it only when one is loaded: a `play()` returning just after Erase can start an episode from the closed library. Cancel `starting` in `stop()`/`markFinished()` and stop unconditionally on close.
- `EpisodePlayer`: pausing during a stall reports the pause only when the 10 s stall timer fires (up to 10 s counted as listening). Report it in `onPlayWhenReadyChanged(false)`.
- `MediaHttp` builds a new OkHttpClient (pool and dispatcher) for every episode load; derive from one shared client with `newBuilder()`.
- Tests: nothing covers `FeedHostAuthenticator` (other host, port, http, a second 401), `EpisodePlayer`'s facts (stall, end, failure), or the video path (rotation, background, Show video; `FakeFeedServer` serves no video). `FakeFeedServer.CANARY` is never asserted.
- `SignInFields` says neither field is offered to autofill, but nothing turns autofill off; set it or fix the comment.
- Show screen paging stops after one failed page read until the next reload: key the paging effect on `nextOffset` too.

## iOS CI: iPad show UI tests fail on main (found 2026-12-07)

- [x] `iosApp/MeTimeUITests` – on the iPad simulator, `NoNetworkUITests.testAShowAsksOnlyItsOwnFeed()`
  and `ShowsUpdatesUITests.testTheCardsCountUpdatesInPlace()` fail in every recent iOS workflow run on
  `main` (runs 47700460026 and 47737026587, and PRs #27–#29), while the same tests pass on iPhone. The
  log gives no assertion text; download the xcresult to see the failing step. Earlier runs also failed
  `ShareFromSafariUITests.testSharingAPageFromSafari()` and
  `ShowsUpdatesUITests.testAFailedCheckSaysSoAndWhenItLastUpdated()` once each. Until fixed, the iOS check
  is red on every PR, so a real iPad regression would be hidden.

  Fixed 2026-12-07. `NoNetworkUITests` reproduced locally: the app reopens on Settings, and on iPad with
  the sidebar closed Settings is a button in the floating bar at the top, which
  `AppLauncher.waitForShell` didn't look for. It now does.
  `testTheCardsCountUpdatesInPlace` passed locally: on CI, launching the app took longer than the fake
  server's 4 s delay, so "1 new" was gone before the test looked. The delay is now 15 s.

## iOS CI: iPhone tests fail on slow runners (found 2026-12-07)

- [x] `iosApp/MeTimeTests`, `iosApp/MeTimeUITests` – on CI's iPhone simulator these tests failed
  while passing locally on the same commit (iPhone 17 simulator):
  - `AudioPlayerControllerTests.aVideoPausesInTheBackgroundAndAudioGoesOn()`: also failed on `main`
    (run 47758295753) and PR #31.
  - `DeleteItemUITests.testTheContextMenuDeletesAndUndoBringsItBack()` and
    `ShareFromSafariUITests.testSharingAPageFromSafari()`: PR #31 (run 47860115367).

  In that run the test step took 58 minutes, so the runner was very slow. The tests are probably
  timing-sensitive: check their waits and timeouts against a slow simulator. GitHub's macOS runners
  were also short of capacity that day: PR #32's iOS job never started ("not acquired by Runner").
  Together with the iPad entry above, the iOS check is red on most PRs.

  Fixed 2026-12-07:
  - `AudioPlayerControllerTests`: its waits only wait for something to happen, so their limit went
    from 5 s to 30 s. A passing run is no slower.
  - `DeleteItemUITests`: the Dynamic Type audit there checks only the Undo capsule. The cards are
    covered by `AccessibilityAuditUITests` and the largest-size snapshots. Why the audit flagged the
    cards only while the capsule was up, and only on CI, is still unexplained: not known to be a false
    positive.
  - Audio clips in those tests are now 120 s, longer than any wait, so a clip ending by itself can't
    pass for an expected pause.
  - `ShareFromSafariUITests`: closes and reopens the share sheet, up to three times, when MeTime isn't
    listed yet.

## iOS CI: accessibility audit passed only on a retry (found 2026-12-07)

- [ ] `iosApp/MeTimeUITests/AccessibilityAuditUITests.swift` –
  `testEveryAreaPassesTheAudit()` (since 2026-12-12 `testTheSettingsAreaPassesTheAudit()`) failed on CI's iPhone simulator, then passed on the retry
  (PR #34, run 47884571375, reported by `scripts/report-retried-tests.py`). The failure: Settings
  (end) in dark mode, Contrast audit on the "Usage diagnostics" row. Check whether the audit caught
  the row mid-transition (a highlight or a switch animating) or a real contrast gap in dark mode
  that shows only at some scroll position, then fix the cause, not the wait.
  Again on 2026-12-09, iPad this time (PR #38, a change that can't affect iOS): both attempts
  failed at `AccessibilityAuditUITests.swift:27` with XCTest's own "Timed out while running
  accessibility audit". On a slow runner a whole-screen audit can outlast XCTest's audit timeout:
  audit smaller parts (one area per call), or check whether a particular screen makes it slow.
  The areas are now separate tests on fresh launches (2026-12-12, see the iOS CI flakes item above).

## Android player: skip buttons swap sides right-to-left (found 2026-12-07)

- [ ] `androidApp/src/main/kotlin/app/metime/android/player/PlayerViews.kt` (`Controls`) – in a
  right-to-left language the Row puts back-15 on the right and forward-30 on the left. Material's
  guidance is that media controls keep their left-to-right order. Wrap the Row in
  `CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr)` and check iOS does
  the same. Found in review of the back-15 label change.

## Dependencies held back (found 2026-12-08)

- [ ] `gradle/libs.versions.toml` – Kotlin stays on 2.4.21: SKIE 0.10.16 (the newest, Oct 2026)
  refuses Kotlin 2.5.0 at configuration ("SKIE 0.10.16 does not support Kotlin 2.5.0"). Dependabot's
  #24 bundled Kotlin 2.5.0 with the Compose BOM; the BOM went in alone (2026.12.00) and #24 was
  closed. When a SKIE release lists 2.5.x, update SKIE and the three Kotlin plugins together and
  run the iOS checks (SKIE shapes the Swift API the iOS app uses).
- [ ] `iosApp/project.yml` – Nuke stays on 13.2.3: Nuke 14.0.0 needs Swift tools 6.4, and Xcode 26.6
  has Swift 6.3.3 ("is using Swift tools version 6.4.0 but the installed version is 6.3.3").
  Dependabot's #23 was closed. When CI's Xcode has Swift 6.4, update `exactVersion` in
  `project.yml`, regenerate, and check Nuke 14's migration notes (a major version: `ImagePipeline`,
  `LazyImage` and the disk cache are what MeTime uses).
- [ ] `.github/dependabot.yml` – Dependabot's Swift package PRs change only the generated
  `MeTime.xcodeproj` and `Package.resolved`, not `project.yml`, the source of truth: the next
  `xcodegen` run undoes them, and CI's "project matches project.yml" check fails. Either stop
  Dependabot's swift updates and bump `project.yml` by hand, or have each such PR updated by hand.

## Facebook post titles review (2026-12-09, lows not fixed in the change)

- `PlaylistUpgrade.DONE_KEY` / `DONE` aren't prefixed with their feature (CLAUDE.md naming rule);
  rename to `PLAYLIST_UPGRADE_DONE_KEY` and so on. The stored key's value must stay the same.
- `FacebookPage.details` scans the page's head for meta tags again after `GeneralPage` did; pass the
  parsed tags through if lookups ever show up in performance traces.

### Facebook visibility review (lows, 2026-12-10)

- [ ] `DuplicateMerge.combine` keeps the kept item's `visibility`/`embeddable` over the merged one's, while a lookup's newest answer wins. Harmless today (both come from the same lookups); align when an opener reads them.
- [ ] `FacebookPage.embed` judges "shows" from details before `clean`, so a picture `clean` later drops still counts as the player showing the item.
- Facebook title trim (review of 38cc337): titles from a share's subject aren't passed through
  `FacebookPage.withoutLead`, so a new share whose lookup finds no title keeps a lead the one-time
  trim removed from older items.
- A lookup running in the iOS Share Extension while the app runs `FacebookTitleTrim` can write the
  old title back (once per device, cosmetic).
- `DetailsLookupServiceTest` uses the title "12K views · A morning run" (no bar); check whether
  Facebook ever uses that form.

## Flaky Android UI test (2026-12-10)

- `YourDataTest.anExportFinishedInTheBackgroundIsSharedOnReturn` failed once on API 36 in CI
  (PR #45) with `CalledFromWrongThreadException`: the export's background thread
  (`ExportService.write` → `Snapshot.sendApplyNotifications`) ran a recomposition that touched
  views while the activity was CREATED. Passed on re-run. Likely the test's Compose effect
  context; check whether the app should send apply notifications from a background thread.

## Playlist live reorder review (lows, 2026-12-11)

- While an entry is held, changes to the playlist wait until it's let go (`PlaylistDragState.listChanged`):
  a page loaded during edge auto-scroll doesn't show, so one drag can't pass the loaded entries; an
  entry removed above the held one mid-drag puts the drop one place off. Rebuild `working` from the
  saved list, keeping the held entry's place.
- No test for a move that fails to save during a drag (`EntryActions.moveThen` reporting false →
  `PlaylistDragState.revert`); a fake `moveThen` in a small Compose test of `EntryList` would cover it.

## Media session fix review (lows, 2026-12-11)
- [ ] `SessionListenerTest` checks `reportingCommands` alone; only the emulator's `PlaybackSessionTest` catches `PlaylistForwardingPlayer` going back to `Player.Listener by listener`.
- [ ] A minified release build's lock screen hasn't been checked by hand (a keep rule for `Player.Listener` guards it).

## Player artwork and skips review (lows, 2026-12-11)
- [ ] The player's artwork (`PlayerArtwork` and the lock screen's) uses the episode's or show's web address, never the show's kept picture (`keptPicturePath`): the core's play plan could hand it out instead (invariant 20/21).

## Play next automatically review (lows, 2026-12-11)
- [ ] No instrumented test yet for an episode from before a playlist ending while the playlist waits on a page or video (`PlaylistRunner.onEnded` now owns it; nothing follows).
- [ ] A playlist's video episode reached in the background is loaded and held paused; consider waiting like a video item (`PlayStep.WaitingInBackground`).

- [ ] 2026-12-18 – `Shows.addShowPage` ("Add item") – a pasted link to a slow site or a large file is read for up to 30 s or 20 MB before it's saved as a link – closing the sheet before then saves nothing; give this read a shorter limit.

## Library filters review (lows, 2026-12-18)
- [ ] `LibraryView`'s error banner and `ShellView`'s `lowStorageBanner` use a top `safeAreaInset` with their own background; Apple recommends `safeAreaBar` for custom bars since iOS 26, as the filter bar does.
- [ ] No screenshot tests of the filter bar, or of the cards' "Length unknown" badge, at the largest text size or right to left, on either app.
- [ ] iOS has no UI test that the Library keeps its place when the top card's length becomes known (Android: `LibraryFilterTest`); the shared `FeedItem.listKey` is tested in the core.

## App icon and splash review (lows, 2026-12-20)
- [ ] No core test that one list never holds the same `listKey` twice when a prepend reads an item in the known-length section while an older page still lists it under "Length unknown" (Compose would crash on duplicate keys).
- [ ] Android's connected tests and the startup benchmark include the 1 second splash hold (iOS UI tests skip it with `-metime-skip-splash-hold`); add a debug switch, or subtract it in the benchmark's notes.
- [ ] Neither app has a UI test that the splash hold ends, or that a repair's progress isn't held back; only the hold's logic is unit tested.
- [ ] Bare `catch` after `Task.sleep` predates this change in `LibraryView.swift`, `UndoCapsule.swift`, `ShowChecks.swift`, `SavedNotice.swift`, `FeedCheckRunner.swift`, `AudioPlayerController.swift` and `AppModel+Sharing.swift`: catch `CancellationError` as `SplashHold` now does.

- **Library repair skips feature 007's v7 additions** (`LibraryRepairer` ALBUM_COLUMNS): `music_album.emptied_at` and the `music_removed_album` table aren't copied. After a repair, an album MeTime put away won't come back with its files on its own, and an album the user deleted may be added again by a rescan. Copy both (the column is missing in v6 sources).

- **A replaced album picture can show stale until the app restarts** (Android `PlayerArtwork` and `EpisodePlayer.artworkPicture`): they load the kept picture by its path, which stays the same when a cover replaces a small one or an artist's photo. Key them by the picture's version, as the Library card does.

- **`PlaybackSessionTest` is flaky when run together with `NoNetworkTrafficTest`** (emulator-5554, 2026-12-23): "the session wasn't told: playing" in 2 of 5 runs on commit 7c27fea and 3 of 5 with the artist photos change; alone it passes every time (6 of 6 on both). Something left over from the other test class delays playback.

## Next and Previous track review (2026-12-23)
- [ ] **Medium.** `PlaybackService`'s `PlaylistForwardingPlayer` extends `ForwardingPlayer`; Media3 now recommends `ForwardingSimpleBasePlayer` (https://developer.android.com/media/media3/exoplayer/customization), which would also replace the `SessionListener` proxy. Predates the change; no wrong behaviour found. Its own task, as it carries every lock-screen control.
- [ ] **Medium.** An album's tracks are loaded one at a time (`AlbumPlayback`), not queued in Media3 as research 007 R7 and T044 decided, so there's a short gap between tracks. T044 is still open.
- [ ] Music plays as `AUDIO_CONTENT_TYPE_SPEECH`, as episodes do; tracks should say `AUDIO_CONTENT_TYPE_MUSIC`.
- [ ] No screenshot test of the full player (a track, right to left, 320 dp wide).
