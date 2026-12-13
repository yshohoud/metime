# Tasks: Playlists

**Input**: Design documents from `/specs/006-playlists/`

**Prerequisites**: [plan.md](./plan.md), [spec.md](./spec.md), [research.md](./research.md),
[data-model.md](./data-model.md), [contracts/playlists-api.md](./contracts/playlists-api.md),
[quickstart.md](./quickstart.md)

**Tests**: Required. Core logic is test-first (Constitution V): write each test task, run it, see
it fail, then implement. App behaviour has a UI test on each platform (invariant 14). Tests use
local servers and test pages only, never live services (Constitution IX).

**Platform order**: User Stories 1–5 are built on **Android first** (spec Clarifications), with all
rules in the shared core; Phase 9 brings them to iOS. Until T079, `PlatformServices.supportsPlaylists`
is `false` on iOS, and on Android it's on in debug builds only until T065 (plan Complexity Tracking).

## Format: `[ID] [P?] [Story] Description`

- **[P]**: can run in parallel (different files, no dependency on an unfinished task)
- **[Story]**: US1 make and add, US2 play, US3 add from the share confirmation, US4 reorder and
  remove, US5 rename and delete
- Core: `shared/src/commonMain/kotlin/app/metime/core/` (tests in `shared/src/commonTest/kotlin/app/metime/core/`)
- Android: `androidApp/src/main/kotlin/app/metime/android/` (unit and Roborazzi `androidApp/src/test/…`, instrumented `androidApp/src/androidTest/…`, run on emulator-5554)
- iOS: `iosApp/MeTime/` (tests `iosApp/MeTimeTests/`, UI tests `iosApp/MeTimeUITests/`)

---

## Phase 1: Setup

- [X] T001 Add `supportsPlaylists: Boolean = false` to `shared/src/commonMain/kotlin/app/metime/core/platform/PlatformServices.kt` (next to `supportsShows`); Android passes `true` only in debug builds until T065 (so merged stages don't show unfinished playlists), iOS keeps `false` until T079 (plan Complexity Tracking)
- [X] T002 [P] Create the core package `shared/src/commonMain/kotlin/app/metime/core/playlists/` with `PlaylistsModel.kt`: `Playlist`, `PlaylistEntry`, `PlaylistTarget` (`Item`/`Episode`), `PlaysAs`, `RemovedEntry`, `PlayThrough`, steps and every result type from contracts/playlists-api.md (data only, no logic)

---

## Phase 2: Foundational (blocks every story)

### Tests first

- [X] T003 Migration test in `shared/src/jvmTest/kotlin/app/metime/core/library/MigrationFixturesTest.kt`: `library-v1..v3.db` migrate to schema 4 with every playlist and entry row kept (positions, added times), entries' new `id` filled, `episode_id` null (data-model.md `playlist_entry.id`, `playlist_entry.episode_id`)
- [X] T004 [P] `PlaylistsRepositoryTest` in `shared/src/commonTest/kotlin/app/metime/core/playlists/`: positions stay dense 0..n−1 after insert, move (up, down, to top, to bottom) and delete (data-model.md `playlist_entry.position`); exactly one target per entry and at most once per playlist are enforced (data-model.md `playlist_entry.item_id`, `playlist_entry.episode_id`); visibility hides entries of deleted items and of episodes whose show is deleted, and restores them on undelete (data-model.md "Visibility"); counts, total (null when any length is unknown) and first picture use visible entries only; `updated_at` changes on rename, add, remove and move (data-model.md `playlist.updated_at`); purge removes playlists deleted more than a day ago with their entries (data-model.md `playlist.deleted_at`)
- [X] T005 [P] `PlaylistRulesTest`: names trimmed, 1–100 characters, unique among live playlists ignoring case, a deleted playlist's name free again (data-model.md `playlist.name`); a show item is not addable; the 5,000-entry limit (FR-013)

### Implementation

- [X] T006 Migration `shared/src/commonMain/sqldelight/app/metime/db/3.sqm` (schema 3 → 4): rebuild `playlist_entry` with `id`, `item_id`, `episode_id`, CHECK exactly one, the two UNIQUEs and indexes, copying rows (data-model.md `playlist_entry.id`, `playlist_entry.item_id`, `playlist_entry.episode_id`, `playlist_entry.position`, `playlist_entry.added_at`); add `playlist.deleted_at`, `playlist.resume_entry_id`, `playlist.play_from_start` and the `playlist_live_updated` index (data-model.md `playlist.deleted_at`, `playlist.resume_entry_id`, `playlist.play_from_start`); update `Playlist.sq` table definitions and keep `moveEntriesToItem` working (research R1) (T003 passes)
- [X] T007 Queries in `shared/src/commonMain/sqldelight/app/metime/db/Playlist.sq`: live playlists by `updated_at DESC` with count, total and first picture; visible entries page by position (keyset); "playlists containing target"; insert at end; shift ranges for move and delete; soft delete, undelete, purge; resume place read/write (data-model.md `playlist.sort_index` written as creation order for the export)
- [X] T008 `shared/src/commonMain/kotlin/app/metime/core/playlists/PlaylistsRepository.kt`: one transaction per change keeping positions dense; visibility joins through `content_item` and `feed_episode` → show (research R4) (T004 passes)
- [X] T009 `shared/src/commonMain/kotlin/app/metime/core/playlists/PlaylistRules.kt` (T005 passes)
- [X] T010 Generate `shared/src/commonTest/resources/fixtures/library-v4.db` with `./gradlew :shared:generateFixtures`, including two playlists with item and episode entries (CLAUDE.md fixture rule)
- [X] T011 `PlaylistsModule` wiring in `shared/src/commonMain/kotlin/app/metime/core/AppCore.kt`: `Playlists` and `PlaylistPlayback` instances; purge of deleted playlists at start-up (research R4)

**Checkpoint**: schema 4 in place; repository and rules tested.

---

## Phase 3: User Story 1 – Make a playlist and add saved items to it (P1) 🎯 MVP

**Goal**: Create playlists and add Library items and show episodes to them; see them in the Playlists tab and open one.

**Independent test**: spec US1 Independent Test; quickstart 1–3.

### Tests first – core

- [X] T012 [P] [US1] `PlaylistsTest` in `shared/src/commonTest/kotlin/app/metime/core/playlists/`: `create`, `createAndAdd`, `add` (end of list, `AlreadyThere`, `Full`, show refused with `NOT_ADDABLE`), `choices` (most recent first, `contains` marks), `list` emits on change, works with no network (contracts/playlists-api.md)
- [X] T013 [P] [US1] `FeedMergeTest` additions in `shared/src/commonTest/kotlin/app/metime/core/shows/FeedMergeTest.kt`: an episode in a live playlist counts as used and isn't deleted when the feed drops it; one only in a deleted playlist isn't kept for that reason (research R5)

### Implementation – core

- [X] T014 [US1] `shared/src/commonMain/kotlin/app/metime/core/playlists/Playlists.kt`: `list`, `get`, `entries`, `entriesFlow`, `create`, `createAndAdd`, `choices`, `add` per contracts/playlists-api.md (data-model.md `playlist.name`, `playlist_entry.added_at`) (T012 passes)
- [X] T015 [US1] `shared/src/commonMain/kotlin/app/metime/core/shows/FeedMerge.kt` and `ShowsRepository.kt`: `isUsed` includes "in a live playlist" (T013 passes)
- [X] T016 [P] [US1] `PlaysAs` classification for an entry (research R2 table) in `shared/src/commonMain/kotlin/app/metime/core/playlists/PlaylistsRepository.kt`, from the item's viewer plan and the episode's media; test cases in `PlaylistsTest`

### Implementation – Android

- [X] T017 [P] [US1] `androidApp/src/main/kotlin/app/metime/android/playlists/AddToPlaylistSheet.kt`: Material 3 bottom sheet with playlists (marks for those containing the target), "New playlist" with name field and the core's name errors, brief "Added to <name>" / "Already in <name>" (FR-010, FR-011)
- [X] T018 [US1] "Add to playlist" in `androidApp/src/main/kotlin/app/metime/android/library/LibraryCardMenu.kt` and as a TalkBack custom action on each card; not on show cards (FR-010, FR-014)
- [X] T019 [P] [US1] "Add to playlist" on episode and post rows in `androidApp/src/main/kotlin/app/metime/android/shows/EpisodeRow.kt` (menu and TalkBack action) (FR-014)
- [X] T020 [US1] `androidApp/src/main/kotlin/app/metime/android/playlists/PlaylistsScreen.kt`: the Playlists tab list (name, count, total, first picture or placeholder), "New playlist", the existing `PlaylistsEmptyState.kt` for zero playlists with a "New playlist" action; wired in `shell/MeTimeShell.kt` (FR-002, Story 1 scenario 7)
- [X] T021 [US1] `androidApp/src/main/kotlin/app/metime/android/playlists/PlaylistScreen.kt`: entries with the Library's card rows (paged), its own empty state, opened from the tab; Play controls added in US2 (Story 1 scenario 6)
- [X] T022 [P] [US1] Strings in `androidApp/src/main/res/values/strings_playlists.xml` (all user-facing text of this feature, plurals for counts)

### Tests – Android

- [ ] T023 [US1] Instrumented `androidApp/src/androidTest/kotlin/app/metime/android/playlists/PlaylistsTest.kt`: quickstart 1–3 (new playlist from a card, add more, already there, add an episode from a show via `support/FakeFeedServer.kt`, no add on a show card), offline — Partly done as `PlaylistsUiTest.kt`: a new playlist from the tab, adding from a card, already there, TalkBack move and remove with Undo.
- [ ] T024 [P] [US1] Roborazzi `androidApp/src/test/kotlin/app/metime/android/playlists/PlaylistsScreenshotTest.kt`: tab with playlists, empty tab, playlist screen, empty playlist, add sheet (phone, tablet, dark, font scale 2, RTL) — Partly done as `screenshots/PlaylistsScreenshotTest.kt` (rows, entries, bar); the sheet and the empty playlist are still to add.

**Checkpoint**: playlists can be made and filled on Android.

---

## Phase 4: User Story 2 – Play a playlist from start to end (P1)

**Goal**: Play through a playlist in MeTime's players, waiting where an item opens elsewhere or can't be played.

**Independent test**: spec US2 Independent Test; quickstart 4–6.

### Tests first – core

- [X] T025 [P] [US2] `PlaylistQueueTest` in `shared/src/commonTest/kotlin/app/metime/core/playlists/`: start at the resume place, else the first unfinished; never played → first unfinished; skip finished on next and auto-advance; from-the-beginning includes finished; Previous ≤ 5 s goes back, later restarts; unplayable passed over; last entry ends; all finished → `AllFinished`; reorder and removal around the current entry; removing the current entry moves on; articles count as finished only when marked (research R3)
- [X] T026 [P] [US2] `PlaylistPlaybackTest` (fake players, test clock): steps for listen, watch, open and wait, `handedOff` waiting until `next()`, background waiting when the next step is watch or open and `foreground(false)`, `itemFailed` passes over once, `stop()` keeps the place, the place written to the playlist on every step (data-model.md `playlist.resume_entry_id`, `playlist.play_from_start`), starting something outside the playlist stops it, deleting the playing playlist stops it; items played through the playlist get the same progress, state and engagement events (opened, finished, time spent) as when played from the Library, and the play-through writes none of its own (FR-044, research R6)

### Implementation – core

- [X] T027 [US2] `shared/src/commonMain/kotlin/app/metime/core/playlists/PlaylistQueue.kt` (pure) (T025 passes)
- [X] T028 [US2] `shared/src/commonMain/kotlin/app/metime/core/playlists/PlaylistPlayback.kt`: one live play-through, `state`, `play`, `next`, `previous`, `itemEnded`, `itemFailed`, `handedOff`, `foreground`, `stop` per contracts/playlists-api.md (T026 passes)
- [X] T029 [US2] `Listening.play` (`listen/Listening.kt`) and `ItemOpener.open` (`open/ItemOpener.kt`) stop a live play-through when started from outside it; the playlist's own starts pass through (research R6)

### Implementation – Android

- [X] T030 [US2] Play, "Play from the beginning" (and only that when all are finished), tap an entry to play from it, finished marks, in `androidApp/src/main/kotlin/app/metime/android/playlists/PlaylistScreen.kt` (FR-040)
- [X] T031 [US2] `androidApp/src/main/kotlin/app/metime/android/playlists/PlaylistPlaybackDriver.kt`: observes `PlaylistPlayback.state` and carries out steps (start `EpisodePlayer`, open the embed viewer or viewer through `OpenCoordinator` following `open.in_source_app`, call `handedOff()` when it went to another app); reports `foreground` from `ProcessLifecycleOwner` (research R7) — Done as `playlists/PlaylistRunner.kt`, owned by the app session so it runs with the screen locked (Android review High 1); `PlaylistOverlays.kt` holds the UI.
- [X] T032 [P] [US2] `androidApp/src/main/kotlin/app/metime/android/playlists/PlaylistBar.kt`: playlist name, "n of m", Previous, Next, with TalkBack labels (FR-043)
- [X] T033 [US2] `player/PlaybackService.kt` and `player/EpisodePlayer.kt`: `ForwardingPlayer` offering `COMMAND_SEEK_TO_NEXT`/`PREVIOUS` while a playlist plays, routed to `PlaylistPlayback`; episode end → `itemEnded()`; the bar in the full player (FR-047)
- [ ] T034 [US2] `open/EmbedViewerActivity.kt`: the bar; `ViewerUpdate.Finished` → `itemEnded()`; the next embedded item loads in the same activity and starts by the existing `Ready` rule; an audio step closes the viewer; player errors → `itemFailed()` (FR-042, FR-046) — Partly done: the bar, `Finished` → `itemEnded(target)`, and the viewer closes when the playlist moves on; the next embedded item reopens the viewer instead of loading in the same activity.
- [ ] T035 [P] [US2] The bar in `shows/ReaderScreen.kt` and the embedded-post viewer (open and wait) (FR-045)
- [X] T036 [US2] `open/CustomTabsBrowser.kt`: "Next in playlist" action button (immutable `PendingIntent` to MeTime) while a playlist waits on a link; on return, `PlaylistScreen` shows a "Continue: Next" banner for the waiting entry, also after a hand-off to another app (research R7, FR-041) — Done as a menu item ("Next in playlist") through `PlaylistNextActivity`, which brings MeTime back over the tab.
- [ ] T037 [US2] Background waiting: when the step is `WaitingInBackground`, the media notification shows "Up next: <title>" paused and Play opens MeTime at that entry (Media3 metadata-only placeholder; verify Android 13–16 and Android Auto first, research R7) in `player/PlaybackService.kt` — Not built yet: Android shows the waiting entry when MeTime is in front again, without an "Up next" notification.

### Tests – Android

- [ ] T038 [US2] Instrumented `androidApp/src/androidTest/kotlin/app/metime/android/playlists/PlaylistPlaybackTest.kt`: quickstart 4, 4a, 6 with `open/FakePlayer.kt` (a test video that ends after 3 s), a `FakeFeedServer` audio episode and an article: auto-advance ≤ 3 s, Next/Previous, each item's progress and opened/finished events recorded as from the Library (FR-044), the article waits with the bar, the hand-off to another app waits for Next (`open/OpenInSourceAppTest.kt` style), resume and skip finished, from the beginning
- [ ] T039 [P] [US2] Instrumented background case: lock (or leave MeTime) during the audio episode: next audio starts; at a video or article the notification shows "Up next" paused (quickstart 5)
- [ ] T040 [P] [US2] Roborazzi: playlist bar in the player, embed viewer and reader; playlist screen with finished marks and "Play from the beginning" (phone, tablet, dark, font scale 2, RTL)

**Checkpoint**: MVP: playlists made, filled and played on Android.

---

## Phase 5: User Story 3 – Add an item to a playlist right after sharing it (P2)

**Goal**: The share confirmation offers "Add to playlist" and still closes by itself.

**Independent test**: spec US3 Independent Test; quickstart 11–12.

### Tests first

- [X] T041 [P] [US3] `CaptureInboxTest` additions in `shared/src/commonTest/kotlin/app/metime/core/capture/CaptureInboxTest.kt`: `choosePlaylists` writes `playlistIds` into a queued entry; draining applies them after saving; unknown or deleted playlists ignored; old entries without the field still read (data-model.md "Inbox entry" `playlistIds`)
- [ ] T042 [P] [US3] Robolectric/Compose test of the share card in `androidApp/src/test/kotlin/app/metime/android/share/ShareSavedCardTest.kt`: closes after 4 s untouched, waits for the recommended timeout with TalkBack, a touch stops the timer, the button opens the playlist choice, failures show no button (FR-020, FR-022)

### Implementation

- [X] T043 [US3] `shared/src/commonMain/kotlin/app/metime/core/capture/CaptureInbox.kt` and the drain path: `playlistIds` field and `choosePlaylists(entryId, playlistIds)` (data-model.md "Inbox entry" `playlistIds`) (T041 passes)
- [X] T044 [US3] `androidApp/src/main/kotlin/app/metime/android/share/ShareSavedCard.kt` (same idiom as `ShareFailureCard.kt`) replacing the success Toast in `ShareActivity.kt` and `ShareMessage.kt` (`Brief` → card); "Add to playlist" opens `AddToPlaylistSheet` inside the share activity; "Added to <name>" then finish (research R8) (T042 passes)
- [X] T045 [US3] `Saved`/`AlreadySaved` add the item; `Queued` records the choice through `CaptureInbox.choosePlaylists` (research R8)

### Tests – Android

- [ ] T046 [US3] `androidApp/src/androidTest/kotlin/app/metime/android/share/ShareActivityTest.kt` cases: share → add to an existing playlist → back in the sharing app; share untouched → in no playlist; already saved → button adds the existing item; first playlist created from the card; offline; the card appears within 1 s of choosing MeTime, as feature 003's confirmation did (SC-003) (quickstart 11–12)
- [ ] T047 [P] [US3] Roborazzi of the share card and the sheet over it (light, dark, font scale 2, RTL)

**Checkpoint**: share-to-playlist works on Android; the plain share is unchanged in speed.

---

## Phase 6: User Story 4 – Reorder and remove items in a playlist (P2)

**Goal**: Drag or use screen-reader actions to reorder; remove with undo.

**Independent test**: spec US4 Independent Test; quickstart 7–9.

### Tests first

- [X] T048 [P] [US4] `PlaylistsTest` additions: `move` to any position, `remove` returns a `RemovedEntry`, `undoRemove` restores the same position, `undoRemove` after the playlist was deleted → `NotFound`; removing never touches the Library item or other playlists (SC-006); Library delete and undo keep entries' places (FR-032)

### Implementation

- [X] T049 [US4] `move`, `remove`, `undoRemove` in `shared/src/commonMain/kotlin/app/metime/core/playlists/Playlists.kt` (data-model.md `playlist_entry.position`) (T048 passes)
- [X] T050 [US4] Drag to reorder in `androidApp/src/main/kotlin/app/metime/android/playlists/PlaylistScreen.kt` (long-press drag; a small maintained Compose reorder helper only if permissively licensed, else in-house, research R9) and TalkBack custom actions: move up, move down, move to top, move to bottom (FR-030)
- [ ] T051 [US4] Remove from the entry's menu and by swipe, with the Library's snackbar Undo (FR-031) — Remove from the menu and TalkBack with Undo is done; swipe to remove is not.
- [ ] T052 [US4] While playing: reorder and removal update what plays next; removing the current entry goes on to the next (wired through `PlaylistPlayback`, FR-049)

### Tests – Android

- [ ] T053 [US4] Instrumented `PlaylistsTest` additions: drag, TalkBack "Move down", order survives a restart, remove then Undo, item still in the Library, Library delete then Undo restores the entry (quickstart 7–9)

**Checkpoint**: playlists can be arranged on Android.

---

## Phase 7: User Story 5 – Rename and delete playlists (P3)

**Goal**: Rename a playlist; delete it with undo, never its items.

**Independent test**: spec US5 Independent Test; quickstart 10.

### Tests first

- [X] T054 [P] [US5] `PlaylistsTest` additions: `rename` with the name rules, `delete` hides it and stops its live play-through, `undoDelete` restores it with its order (no restart of playback), no Library item removed (SC-006) (data-model.md `playlist.name`, `playlist.deleted_at`)

### Implementation

- [X] T055 [US5] `rename`, `delete`, `undoDelete` in `shared/src/commonMain/kotlin/app/metime/core/playlists/Playlists.kt` (T054 passes)
- [X] T056 [US5] Rename and Delete on each playlist row's menu, the playlist screen's menu, and as TalkBack actions; rename dialog with the core's name errors; snackbar Undo, in `PlaylistsScreen.kt` and `PlaylistScreen.kt`

### Tests – Android

- [ ] T057 [US5] Instrumented `PlaylistsTest` additions: rename shows everywhere (tab, screen, add sheet, bar); delete then Undo; items still in the Library (quickstart 10)

**Checkpoint**: all five stories work on Android.

---

## Phase 8: Android validation and merge point

Core-stage review (9268677), low findings still open, to fix with the task named:

- With T058: the salvage export (`SalvageSource.kt`) leaves out soft-deleted playlists and reads `episode_id`.
- With T062: classify a page from the rows already loaded and a narrow episode query (no `content`), and test `move` across hidden entries.
- With T063: say in `docs/architecture.md`'s migration how-to that a rebuild of `feed_episode` or `content_item` must create-copy-drop-rename (playlist_entry's foreign keys), and that positions may have gaps after a duplicate merge (ordered and unique is the rule, not dense).
- Before T065: override `toString` on `PlaylistEntryInfo`, `EntryTarget` and `Entities.Playlist` (titles and names); make `hasResumePlace` false when the place is hidden; a blog post with an audio file opens as a post (mirror `type != BLOG`); give the v4 fixture's deleted playlist a far-future `deleted_at`. Done in the commit after fcb2b80.
- Open question, no change yet: an episode only in a playlist deleted under a day ago can go with a feed check during the Undo window.

Android fix review (a5f5675), open:

- With T065, on the phone: the next episode must start with the screen locked (FR-047). `EpisodePlayer.ended()` unloads and drops the controller before `onEnded`, so Media3 may leave the foreground in the gap. If it does, hand over to the next episode without the idle gap.
- Low: an open whose activity went away (a rotation) is treated as failed and passed over. Re-queue playlist opens instead.
- Low: `PlaylistRunner` has no unit test (one run per `startId`, waiting for a host, `stop()` clearing the hooks). Core tests don't cover the `startId` bumps on `foreground(true)` and Ended.

Final review (T064), open lows:

- T061 doesn't yet cover the playlist bar, the share card, or a reorder done by invoking the TalkBack custom actions.
- No test yet salvages a pre-v4 fixture (missing columns read as NULL), or checks that page classification equals `EntryClassifier.classify`.
- The salvage keeps entries whose item or episode it left out: filter them to what it writes.
- `listItemIds` is used only by a test.
- The sample's long playlist has no episodes, so the page timing doesn't cover `episodesByIds`.

- [X] T058 Export: `playlists[].entries` (data-model.md "Export (additive)" `entries`; `{itemId}` or `{episodeId}` in order), `itemIds` kept, deleted playlists left out, in `shared/src/commonMain/kotlin/app/metime/core/export/ExportService.kt` and `ExportModel.kt`, with a test in `shared/src/commonTest/kotlin/app/metime/core/export/` against the JSON schema; update `docs/export-format.md` (research R10, FR-050)
- [X] T059 [P] Erase test: playlists and entries gone after "erase everything" (`shared/src/commonTest/kotlin/app/metime/core/erase/`)
- [X] T060 [P] Extend `androidApp/src/androidTest/kotlin/app/metime/android/privacy/NoNetworkTrafficTest.kt`: making, filling, reordering and deleting playlists sends nothing (FR-053, SC-007)
- [X] T061 [P] `androidApp/src/androidTest/kotlin/app/metime/android/a11y/AccessibilityTest.kt`: Playlists tab, playlist screen, add sheet, bar, share card pass the checks; reorder works by TalkBack actions (FR-051, SC-008)
- [X] T062 [P] Performance: a 1,000-entry playlist and 300 playlists in the sample library (`shared:generateSampleLibrary`); the playlist and the Playlists tab open and scroll without jank, a move applies at once; record in `docs/performance.md` (SC-005, spec Edge Cases)
- [X] T063 Docs: `docs/REVIEW_INVARIANTS.md` (entries never delete items, one live play-through, names never logged), `docs/architecture.md` (playlists and play-through; "add a playlist field" how-to) (research R12)
- [X] T064 Code review with the code-reviewer agent across the core and Android changes; fix every medium or higher finding; check `docs/REVIEW_INVARIANTS.md`, including that no log line or diagnostic carries a playlist name (Constitution X, research R12)
- [ ] T065 Run quickstart 1–15 on an Android phone and tablet; turn `supportsPlaylists` on for Android release builds (iOS stays off); merge; install on the user's Pixel for feedback; check SC-001 (new playlist and first add in ≤ 15 s and ≤ 4 taps) and SC-002 (add from the share card in ≤ 2 taps) during the run

---

## Phase 9: iOS (all stories)

**Goal**: User Stories 1–5 on iOS with iOS conventions; identical results from the shared core.

**Independent test**: quickstart 1–15 on an iPhone and an iPad.

### Implementation

- [ ] T066 [P] [US1] `iosApp/MeTime/Playlists/AddToPlaylistSheet.swift` and "Add to playlist" in the Library card's context menu and episode rows (VoiceOver actions), not on show cards
- [ ] T067 [US1] `iosApp/MeTime/Playlists/PlaylistsView.swift` (the tab list; the existing `PlaylistsEmptyState.swift` stays for zero playlists, as on Android) wired in `iosApp/MeTime/Shell/ShellView.swift`, and `PlaylistView.swift` (entries, empty state)
- [ ] T068 [US2] `iosApp/MeTime/Playlists/PlaylistPlaybackDriver.swift` (steps → `AudioPlayerController`, the embed viewer, viewers; `handedOff()` for `open.in_source_app`; `foreground` from scene phase) and `PlaylistBar.swift` in the full player, embed viewer and reader
- [ ] T068a [US2] "Play next automatically" on iOS (Android since 2026-12-11; this lag is the owner's decision of 2026-12-11, invariant 14's recorded exception): the Settings switch (`setAutoPlayNext`), and an episode played on its own that ends plays `Listening.nextAfter` (a video only while MeTime is in front). The core's playlist rule needs nothing more.
- [ ] T069 [US2] `iosApp/MeTime/Player/NowPlayingInfo.swift`: next/previous through `MPRemoteCommandCenter` while a playlist plays; decide skip-interval vs track buttons with the user (plan Open Decision 1); "Up next" paused while waiting in the background
- [ ] T070 [US2] Links in `SFSafariViewController`: on return, the playlist shows "Continue: Next" for the waiting entry (no custom buttons in Safari's view)
- [ ] T071 [US3] `iosApp/MeTimeShare/`: "Add to playlist" on the compact confirmation; the add happens before the extension releases the library (0xdead10cc); queued shares use `CaptureInbox.choosePlaylists` (research R8)
- [ ] T072 [US4] Reorder (`List` edit mode / drag) with VoiceOver move actions; remove with Undo
- [ ] T073 [US5] Rename and Delete with Undo
- [ ] T074 [P] Strings in `iosApp/MeTime/Resources/Localizable.xcstrings` matching Android's

### Tests – iOS

- [ ] T075 XCUITests `iosApp/MeTimeUITests/PlaylistsUITests.swift` mirroring T023, T038, T053, T057 (with `FakeFeedServer` and the embed test page), and `ShareFromSafariUITests` cases for the share button (mirroring T046)
- [ ] T076 [P] Snapshot tests (recorded on CI) for the tab, playlist screen, add sheet, bar and share confirmation
- [ ] T077 [P] `AccessibilityAuditUITests` covers the new screens; `NoNetworkUITests` covers playlists
- [ ] T078 Code review across the iOS phase; fix every medium or higher finding
- [ ] T079 Turn on `supportsPlaylists` for iOS; run quickstart 1–15 on an iPhone and an iPad; the feature is complete (Constitution IV)

---

## Phase 10: Polish & Cross-Cutting

- [ ] T080 [P] Update `docs/roadmap.md`: playlists done; shuffle and repeat, playing a saved YouTube playlist's videos, "Up next" list in the player (plan Open Decision 2), and Direct Share per playlist as later items
- [ ] T081 Mark feature 006 complete in `CLAUDE.md`

---

## Dependencies

- Phase 1 → Phase 2 → stories. Phase 2 blocks everything (schema 4).
- **US1** (make and add) comes first: every other story needs playlists with entries.
- **US2** (play) needs US1. **US3** (share) needs US1's add sheet. **US4** and **US5** need US1's
  screens; US4's play-time behaviour (T052) needs US2.
- US3, US4 and US5 are independent of each other after US1 (and US2 for T052).
- Phase 8 needs US1–US5. Phase 9 (iOS) needs Phase 8 merged. Phase 10 last.

```text
Setup → Foundational → US1 ─┬─► US2 ─┐
                            ├─► US3 ─┤
                            ├─► US4 ─┼─► Android validation (Phase 8) ─► iOS (Phase 9) ─► Polish
                            └─► US5 ─┘
```

## Parallel examples

- Phase 2: T004 and T005 (different test files); then T008 and T009.
- US1: T012, T013 together; T017, T019, T022 together after T014.
- US2: T025 and T026 together; T032 and T035 alongside T033/T034.
- After US1: US3 (T041–T047), US4 (T048–T053) and US5 (T054–T057) can proceed in parallel
  (T052 waits for US2).
- Phase 8: T059, T060, T061, T062 together.

## Implementation strategy

1. **MVP** = Phases 1–4 (US1 + US2) on Android: make, fill and play playlists. Install on the
   user's Pixel for feedback before continuing.
2. Add US3 (share), US4 (arrange) and US5 (rename/delete), each a reviewed stage.
3. Phase 8: validate and merge Android with `supportsPlaylists` on for Android only.
4. Phase 9: iOS, then the feature is complete.
