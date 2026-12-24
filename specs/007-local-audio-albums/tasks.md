# Tasks: Music albums from local folders

**Input**: Design documents from `/specs/007-local-audio-albums/`

**Prerequisites**: [plan.md](./plan.md), [spec.md](./spec.md), [research.md](./research.md),
[data-model.md](./data-model.md), [contracts/local-music-api.md](./contracts/local-music-api.md),
[contracts/folder-scan.md](./contracts/folder-scan.md), [quickstart.md](./quickstart.md)

**Tests**: Required. Core logic is test-first (Constitution V): write each test task, run it, see it
fail, then implement. App behaviour has a UI test on each platform (invariant 14). Tests use
generated fixture audio only, never the owner's music (research R12).

**Platform order**: core first (Phase 2), then each story on both platforms (Constitution IV,
research R13). Until T078, `PlatformServices.supportsMusicFolders` is `true` in debug builds only,
so merged stages never show an unfinished feature.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: can run in parallel (different files, no dependency on an unfinished task)
- **[Story]**: US1 add and see, US2 play, US3 stay in step, US4 poorly tagged folders
- Core: `shared/src/commonMain/kotlin/app/metime/core/` (tests in `shared/src/commonTest/kotlin/app/metime/core/`)
- Android: `androidApp/src/main/kotlin/app/metime/android/` (unit and Roborazzi `androidApp/src/test/…`, instrumented `androidApp/src/androidTest/…`, run with `ANDROID_SERIAL=emulator-5554`)
- iOS: `iosApp/MeTime/` (tests `iosApp/MeTimeTests/`, UI tests `iosApp/MeTimeUITests/`)

---

## Phase 1: Setup

- [X] T001 Add `supportsMusicFolders: Boolean = false` to `shared/src/commonMain/kotlin/app/metime/core/platform/PlatformServices.kt`; Android and iOS pass `true` in debug builds only until T078
- [ ] T002 [P] Add `androidx.media3:media3-inspector` at the Media3 version already used (1.11.1) to `gradle/libs.versions.toml` and `androidApp/build.gradle.kts` (research R6); confirm `./gradlew :androidApp:assembleDebug` and licence list (`scripts/` licence script) still pass
- [X] T003 [P] Write `scripts/make-music-fixtures.sh` (ffmpeg): 3 s silent MP3 and M4A files with known title, artist, album, album artist, track "n/N", disc, date, genre and a 64 px embedded cover; an album split over `Disc 1`/`Disc 2` folders; a compilation (different track artists, no album artist); an untagged MP3; a folder picture `cover.jpg`; a file named `.wma` that isn't playable; an M4A with a freeform key and an MP3 with a TXXX frame, both holding the marker `PRIVATE-MARKER` outside the allow-list; output to `androidApp/src/androidTest/assets/music/` and `iosApp/MeTimeUITests/Music/` (the core never reads files, so it needs none); commit the generated files (research R12)
- [X] T004 [P] Add the iOS required-reason entry `NSPrivacyAccessedAPICategoryFileTimestamp` with reasons `3B52.1` and `C617.1` to `iosApp/MeTime/PrivacyInfo.xcprivacy` (research R10)

---

## Phase 2: Foundational (blocks every story)

### Schema and migration

- [X] T005 Write failing `shared/src/commonTest/kotlin/app/metime/core/db/MusicSchemaTest.kt`: a fresh v6 database has `music_folder`, `music_album`, `music_track` and `engagement_event.track_id`; `music_folder.platform_ref` is unique; `music_album.album_key` is unique; `(music_track.folder_id, music_track.file_ref)` is unique; deleting the album's `content_item` cascades to `music_album` and `music_track`; deleting a track sets `engagement_event.track_id` to NULL (data-model.md)
- [X] T006 Create `shared/src/commonMain/sqldelight/app/metime/db/MusicFolder.sq` with the `music_folder` table per data-model.md (`MusicFolder.platform_ref`, `MusicFolder.display_name`, `MusicFolder.access`, scan timestamps) and its queries (insert, byRef, byId, setAccess, replaceRef, list, delete)
- [X] T007 Create `shared/src/commonMain/sqldelight/app/metime/db/MusicAlbum.sq` per data-model.md (`MusicAlbum.album_key`, `MusicAlbum.title_missing`, `MusicAlbum.artist`, `MusicAlbum.artist_kind`, `MusicAlbum.release_date`, `MusicAlbum.genre`, `MusicAlbum.track_count`, `MusicAlbum.skipped_unplayable`, `MusicAlbum.skipped_unreadable`, `MusicAlbum.resume_track_id`) with queries (insert, byKey, byItem, update details, update counts, setResume)
- [X] T008 Create `shared/src/commonMain/sqldelight/app/metime/db/MusicTrack.sq` per data-model.md (`MusicTrack.file_ref`, `MusicTrack.sort_path`, `MusicTrack.file_size`, `MusicTrack.file_modified_at`, `MusicTrack.title`, `MusicTrack.artist`, `MusicTrack.disc_number`, `MusicTrack.track_number`, `MusicTrack.duration_seconds`, `MusicTrack.playable`, `MusicTrack.skip_reason`, `MusicTrack.state`, `MusicTrack.progress_seconds`, `MusicTrack.last_played_at`), both indexes, and queries (upsert by folder+ref, listing facts by folder, album tracks in order, delete by ids, set state/progress)
- [X] T009 Add `track_id` (`EngagementEvent.track_id` per data-model.md) and its partial index to `shared/src/commonMain/sqldelight/app/metime/db/EngagementEvent.sq`, and write `shared/src/commonMain/sqldelight/app/metime/db/migrations/5.sqm` creating T006–T008's tables and the column (data-model.md Migration 5 → 6); bump the schema version where `LibraryMigrator` reads it; T005 passes
- [X] T010 Run `./gradlew :shared:generateFixtures` to add `shared/src/commonTest/resources/fixtures/library-v6.db` (an album, three tracks, a folder, an event with `track_id`); extend the fixture generator in `shared/src/jvmTest/` and the row checks in `MigrationFixturesTest` so every v1–v5 fixture migrates to v6 and every row survives (FR-052)

### Pure rules (test-first)

- [X] T011 [P] Write failing `shared/src/commonTest/kotlin/app/metime/core/music/TagTextTest.kt` (research R8): trims, NFC-normalises, strips control and bidi-override characters, caps `MusicTrack.title` and `MusicAlbum` title text at 500 chars (data-model.md), empty after cleaning → null
- [X] T012 [P] Write failing `shared/src/commonTest/kotlin/app/metime/core/music/TagValuesTest.kt`: track "3", "3/12", " 03 " → 3, "0"/"abc"/"1000" → null (bounds of `MusicTrack.track_number` in data-model.md); disc "2/2" → 2, "100" → null (`MusicTrack.disc_number`); dates "1987" → year, "2005-01" → month, "2005-01-25T00:00:00Z" → day, "garbage" → null (`MusicAlbum.release_date` precision); genre "(17)", "17" → "Rock", "Rock" → "Rock", "(255)" → null
- [X] T013 Implement `shared/src/commonMain/kotlin/app/metime/core/music/TagText.kt` and `TagValues.kt` (with the ID3v1 genre table) until T011–T012 pass
- [X] T014 Create `shared/src/commonMain/kotlin/app/metime/core/music/MusicModel.kt`: `MusicFolder`, `FolderAccess` (`MusicFolder.access` values), `Album`, `Track`, `ArtistKind` (`MusicAlbum.artist_kind` values), `NamePlaceholder`, `TrackState` (`MusicTrack.state` values), `SkipReason` (`MusicTrack.skip_reason` values), `ListedFile`, `ReadFile`, `TrackTags`, `CoverCandidate`, `ScanTicket`, `ScanReason`, `ScanSummary` (contracts/local-music-api.md, folder-scan.md); unknown stored values map to Unknown; every `toString()` omits titles, names, paths and references (FR-050)
- [X] T015 Write failing `shared/src/commonTest/kotlin/app/metime/core/music/AlbumGroupingTest.kt` (research R2): groups by album + album artist only, never folder or file names (FR-010: two fixtures with swapped folder names group by tags); case/space/NFC variants are one album; the same album across Disc 1/Disc 2 folders is one album; album artist falls back to the shared track artist, then `VARIOUS_ARTISTS`, then `UNKNOWN_ARTIST`; no album tag → one "Unknown album" per containing folder ref; order disc → track → unnumbered by `sort_path` then ref; earliest release date with its precision; most common genre; `MusicAlbum.album_key` stable across runs (data-model.md)
- [X] T016 Implement `shared/src/commonMain/kotlin/app/metime/core/music/AlbumGrouping.kt` until T015 passes

### Repository and core entry point

- [X] T017 Write failing `shared/src/commonTest/kotlin/app/metime/core/music/MusicRepositoryTest.kt`: an album writes a `content_item` with `kind='album'`, `source='your_files'`, `local_ref='album:'||album_key` (data-model.md `content_item` new kind), length = sum of playable tracks, cover via `KeptPictures`; re-merging the same album updates in place
- [X] T018 Implement `shared/src/commonMain/kotlin/app/metime/core/music/MusicRepository.kt` (SQL only, one transaction per call) until T017 passes; add `ItemKind.Album` to the item model and map it in the Library row mapper
- [X] T019 Create `shared/src/commonMain/kotlin/app/metime/core/music/Music.kt` (empty-bodied API from contracts/local-music-api.md) and expose `AppCore.music`; wire into `AppCore` construction and the SKIE export; `./gradlew :shared:allTests` builds on JVM and iOS

**Checkpoint**: schema 6 migrates every fixture; grouping, tags and text rules are tested; the core API compiles on both platforms.

---

## Phase 3: User Story 1 – Add an album and see it in the Library (P1) 🎯 MVP

**Goal**: pick a folder; every album inside it appears in the Library with cover, title, artist, year, track count and length from tags (FR-001–006, FR-010–017, FR-020–022).

**Independent test**: on each platform, add the fixture folder → the albums show with the tagged names and cover, and opening one shows its tracks in disc/track order.

### Tests (write first, see fail)

- [ ] T020 [P] [US1] Write failing `shared/src/commonTest/kotlin/app/metime/core/music/MusicScanTest.kt`: `addFolder` stores a folder (`MusicFolder.platform_ref` unique; adding the same ref again → `AlreadyAdded`); `beginScan` returns null while one runs (research R3); `listing` asks for every new file and none unchanged on the second scan (ref + size + modified); `tags` batches of ≤ 25 merge into albums in one transaction each, so albums appear before the scan ends; a batch for a removed folder is ignored; the private-tag fixture leaves no `PRIVATE-MARKER` anywhere in the database (FR-016)
- [ ] T021 [P] [US1] Write failing `shared/src/commonTest/kotlin/app/metime/core/music/AlbumScreenTest.kt`: `album(itemId)` emits the album with tracks ordered per R2, release date at full precision, genre, skipped counts, folder access
- [ ] T022 [P] [US1] Write failing tests in `shared/src/commonTest/kotlin/app/metime/core/feed/` that an album row has kind `ALBUM`, `AlbumSummary(trackCount, artist, artistKind, year)` and its length, matches Type → Audio and the length filters, and never lists a track as a Library item (FR-020)

### Core

- [ ] T023 [US1] Implement `AlbumMerge` in `shared/src/commonMain/kotlin/app/metime/core/music/AlbumMerge.kt` (pure plan: new/changed/unchanged files, albums touched) and the scan functions of `Music.kt` (`addFolder`, `beginScan`, `listing`, `tags`, `finishScan` without removals yet, `folders`) until T020 passes; scan throttling: at most once per 5 min per folder except `ADDED` and `OPENED`
- [ ] T024 [US1] Implement `Music.album(itemId)` and the feed mapping (`AlbumSummary`, filters) until T021–T022 pass
- [ ] T025 [US1] Cover selection in `AlbumMerge`: embedded cover of the first track in order that has one, else a folder picture (cover/folder/front preferred, else the only picture), else none; pictures over 20 MB ignored; kept through `KeptPictures` (research R6, FR-012); tests added to `MusicScanTest.kt` first

### Android

- [ ] T026 [P] [US1] `androidApp/src/main/kotlin/app/metime/android/music/FolderAccess.kt`: `OpenDocumentTree` launcher, `takePersistableUriPermission(READ)`, state check per contracts/folder-scan.md catching only `SecurityException`, `FileNotFoundException`, `IllegalArgumentException` (research R4, Constitution XI); unit test with a fake resolver
- [ ] T027 [P] [US1] `androidApp/src/main/kotlin/app/metime/android/music/FolderWalker.kt`: `DocumentsContract` child queries with an explicit stack on `Dispatchers.IO`, audio by MIME with extension fallback, pictures noted per folder, pages of 500 (research R5); unit test with a fake provider tree 6 levels deep
- [ ] T028 [P] [US1] `androidApp/src/main/kotlin/app/metime/android/music/TagReader.kt`: Media3 `MetadataRetriever` (`@OptIn(UnstableApi::class)` confined here) → `MediaMetadata.populateFromMetadata` → `TrackTags`; never raw entries; covers reduced to ≤ 1024 px JPEG in the core's temp dir; playable by format (WMA → false) (research R6, R9); instrumented test on the fixture assets incl. the private-atom file
- [ ] T029 [US1] `androidApp/src/main/kotlin/app/metime/android/music/MusicScanRunner.kt`: drives listing → tags → finishScan for a folder in a coroutine scope that survives the screen, exposes progress ("Reading 120 of 900") as a `StateFlow` (FR-006)
- [ ] T030 [US1] `androidApp/src/main/kotlin/app/metime/android/music/AddMusicEntry.kt` + Add item sheet: "Add music from a folder" (with the hint to choose the music folder, research R4), shows the reading banner on the Library; strings in `androidApp/src/main/res/values/strings.xml` (placeholders "Unknown album", "Unknown artist", "Various artists", "Track %d", "Untitled track")
- [ ] T031 [US1] Album card in the Library (cover, title, artist, year, "N tracks", length) and `androidApp/src/main/kotlin/app/metime/android/music/AlbumScreen.kt` (cover, title, artist, full release date, genre, tracks with number, title, length) (FR-020–022); Roborazzi screenshots for the card and the screen in light, dark and large text
- [ ] T032 [US1] Instrumented `androidApp/src/androidTest/kotlin/app/metime/android/music/AddAlbumTest.kt`: a test hook supplies the fixture folder (SAF can't be driven from tests, research R12); albums appear with tagged names; opening one shows ordered tracks; accessibility checks pass on a 320×640 dp screen

### iOS

- [ ] T033 [P] [US1] `iosApp/MeTime/Music/SecurityScope.swift` (paired start/stop, the only owner of scopes) and `iosApp/MeTime/Music/FolderAccess.swift` (`.fileImporter([.folder])`, `.minimalBookmark`, resolve with stale refresh via `replaceRef`, unreachable vs revoked per contracts/folder-scan.md) (research R4); Swift Testing for scope pairing
- [ ] T034 [P] [US1] `iosApp/MeTime/Music/FolderWalker.swift`: one coordinated read, `FileManager.enumerator` with prefetched keys, hidden files and packages skipped, iCloud not-downloaded files listed without reading (research R5)
- [ ] T035 [P] [US1] `iosApp/MeTime/Music/TagReader.swift`: `AVURLAsset` async metadata filtered by the identifier allow-list in research R6; iTunes `trkn`/`disk` from `dataValue`; `load(.isPlayable)`; covers reduced to ≤ 1024 px JPEG; Swift Testing on the fixture files incl. the private-atom file (no `PRIVATE-MARKER` in any output)
- [ ] T036 [US1] `iosApp/MeTime/Music/MusicScanRunner.swift`: listing → tags → finishScan off the main actor, progress for the banner (FR-006)
- [ ] T037 [US1] Add item entry "Add music from a folder", Library album card and `iosApp/MeTime/Music/AlbumView.swift` (FR-020–022); placeholders in `iosApp/MeTime/Resources/Localizable.xcstrings`; snapshot tests for card and screen
- [ ] T038 [US1] XCUITest `iosApp/MeTimeUITests/AddAlbumUITests.swift`: a debug launch argument imports `iosApp/MeTimeUITests/Music/`; albums appear with tagged names; opening one shows ordered tracks

**Checkpoint**: US1 works on both platforms; MVP.

---

## Phase 4: User Story 2 – Play an album (P1)

**Goal**: play an album or a track in order with system controls; listening never marks anything finished (FR-030–035, SC-004, SC-009).

**Independent test**: play the fixture album; track 2 follows track 1; the lock screen shows next/previous and the cover; after the last track nothing is finished and Play starts at track 1.

### Tests (write first, see fail)

- [ ] T039 [P] [US2] Write failing `shared/src/commonTest/kotlin/app/metime/core/listen/MusicListeningTest.kt` (research R7, FR-032): engaged 10 s → track and album `in_progress`; played to its end → `MusicTrack.progress_seconds` back to 0, `MusicTrack.state` stays `in_progress`, album never `finished`; "Mark as finished" on the album doesn't change tracks; `markTrack` finished/not finished per data-model.md State transitions; events carry `EngagementEvent.track_id` and `item_id` = album (FR-034); time spent < 2 s not recorded
- [ ] T040 [P] [US2] Write failing `shared/src/commonTest/kotlin/app/metime/core/listen/PlayAlbumTest.kt`: `playAlbum` returns `PlayPlan.LocalAlbum` with playable tracks only, in order, `folderRefs` for each folder, start at `MusicAlbum.resume_track_id` and its progress less 5 s ("Continue"), from track 1 after the last track (FR-033), `fromTrackId` overrides; `NotPlayable(FOLDER_UNREACHABLE | FOLDER_REVOKED | NO_PLAYABLE_TRACKS)`; `nextTrack` honours Play next automatically (FR-031)
- [ ] T041 [P] [US2] Write failing test in `shared/src/commonTest/kotlin/app/metime/core/playlists/` that an album entry in a playlist expands to its playable tracks in order (FR-035)

### Core

- [ ] T042 [US2] Add `PlayPlan.LocalAlbum`, `QueuedTrack`, `NextTrack` and the music rule set of `ListeningSession` (`trackChanged`) in `shared/src/commonMain/kotlin/app/metime/core/listen/` until T039–T040 pass
- [ ] T043 [US2] Expand album entries in `PlaylistQueue` (`shared/src/commonMain/kotlin/app/metime/core/playlists/`) until T041 passes

### Android

- [ ] T044 [US2] Music queue in `androidApp/src/main/kotlin/app/metime/android/player/`: `setMediaItems` of tree document URIs with `MediaMetadata` (title, artist, album, track number, `artworkUri` = kept cover), constant-bitrate seeking for MP3/ADTS, session facts incl. `trackChanged` (research R7, R9)
- [ ] T045 [US2] `PlaybackService.kt`: media button preferences previous/next while a music item is current, skip 15/30 otherwise; `onPlayerError` source error → stop and re-check the folder (research R7)
- [ ] T046 [US2] Album screen Play/Continue and tap-a-track; mini player and full player show track title, artist and album cover; track Mark as finished/not finished menu
- [ ] T047 [US2] Instrumented `androidApp/src/androidTest/kotlin/app/metime/android/music/PlayAlbumTest.kt`: play, next track follows within 1 s (SC-004), previous, end of album leaves nothing finished (SC-009)

### iOS

- [ ] T048 [US2] Album queue in `iosApp/MeTime/Player/AudioPlayerController.swift` on `AVQueuePlayer` (current + next queued, own list for previous), folder scope held while its tracks are queued (research R7)
- [ ] T049 [US2] `iosApp/MeTime/Player/NowPlayingInfo.swift` and remote commands: next/previous on and skip ±15/30 off for music; album, artist, track number, `MPMediaItemArtwork` with a `@Sendable` handler from the kept cover
- [ ] T050 [US2] Album view Play/Continue, tap-a-track, mini and full player track display, track mark menu
- [ ] T051 [US2] XCUITest `iosApp/MeTimeUITests/PlayAlbumUITests.swift`: play, next follows, end of album leaves nothing finished; Swift Testing for scope release when the queue leaves the folder

**Checkpoint**: US1 + US2 work on both platforms.

---

## Phase 5: User Story 3 – The album stays in step with its folder (P2)

**Goal**: added and removed files are picked up; a missing card or lost access is clear and recoverable; deleting asks and never touches files (FR-040–044, SC-006).

**Independent test**: remove a fixture file and rescan → its track goes, progress of others kept; make the folder unreachable → album says it can't be found and is kept; reachable again → plays with its progress; delete the album → confirmation, Undo, files unchanged.

### Tests (write first, see fail)

- [ ] T052 [P] [US3] Write failing tests in `MusicScanTest.kt`: `finishScan(complete=true)` removes gone tracks (events kept with `track_id` NULL), an album with no tracks left is removed to Recently deleted; `complete=false` removes nothing; a changed file re-reads tags and keeps progress; new files join their album
- [ ] T053 [P] [US3] Write failing `shared/src/commonTest/kotlin/app/metime/core/music/FolderAccessStateTest.kt`: `setAccess` changes `MusicFolder.access` and album `availability` (all folders unreachable or revoked → unavailable; data-model.md State transitions); `replaceRef` restores `ok` and tracks match by `MusicTrack.file_ref` with progress kept (FR-042); `removeFolderGrantIfUnused` returns the ref only when no live album uses the folder
- [ ] T054 [US3] Implement removals, change handling and access states in `Music.kt`/`AlbumMerge.kt` until T052–T053 pass

### Android

- [ ] T055 [US3] Scan triggers: on album opened and on app foreground (`ProcessLifecycleOwner`, throttled by the core), never in the background (research R3)
- [ ] T056 [US3] Unavailable album card and album screen states ("Can't find this album's music" with Try again; "MeTime can no longer open this folder" with Choose the folder again → `OpenDocumentTree` with the old URI as start → `replaceRef`); grant released via `removeFolderGrantIfUnused` after Undo expires and on Erase
- [ ] T057 [US3] Delete album confirmation text says files stay on the device (FR-043); instrumented test `androidApp/src/androidTest/kotlin/app/metime/android/music/AlbumInStepTest.kt` with the test hook simulating unreachable and revoked

### iOS

- [ ] T058 [US3] Scan triggers on album opened and `scenePhase == .active`, never in the background
- [ ] T059 [US3] Unavailable states, Choose the folder again (`.fileImporter` → new bookmark → `replaceRef`), bookmark dropped via `removeFolderGrantIfUnused`; delete confirmation text
- [ ] T060 [US3] XCUITest `iosApp/MeTimeUITests/AlbumInStepUITests.swift` with a debug override for unreachable and revoked

**Checkpoint**: US1–US3 on both platforms.

---

## Phase 6: User Story 4 – Folders that aren't perfectly tagged (P3)

**Goal**: missing tags get placeholders, never file or folder names; unplayable and unreadable files are counted (FR-010, FR-014, FR-044).

**Independent test**: add the untagged and WMA fixtures → "Unknown album" / "Unknown artist" / "Track N" / "Untitled track" placeholders, a placeholder cover, and "1 file can't play here".

- [ ] T061 [P] [US4] Write failing tests in `AlbumGroupingTest.kt` and `MusicScanTest.kt`: `MusicAlbum.title_missing` set and `content_item.title` holds the fixed internal value (data-model.md); `MusicTrack.title` NULL → `TRACK_NUMBER` when numbered else `UNTITLED_TRACK`; `MusicAlbum.skipped_unplayable`/`skipped_unreadable` counted from `MusicTrack.playable`/`MusicTrack.skip_reason`; a folder of only unplayable files adds no album and the scan summary says why
- [ ] T062 [US4] Implement until T061 passes
- [ ] T063 [P] [US4] Android: placeholder text and generated placeholder cover on card, screen, players and lock screen; skipped note on the album screen; Roborazzi screenshot
- [ ] T064 [P] [US4] iOS: the same in `AlbumView.swift`, card and players; snapshot test
- [ ] T065 [US4] UI tests on both platforms (`androidApp/src/androidTest/kotlin/app/metime/android/music/PoorlyTaggedTest.kt`, `iosApp/MeTimeUITests/PoorlyTaggedUITests.swift`): placeholders shown, no fixture file or folder name appears anywhere on screen

---

## Phase 7: Polish & cross-cutting

- [ ] T066 [P] Export: write failing tests in `shared/src/commonTest/kotlin/app/metime/core/export/` that albums and tracks are exported with details, state, progress and notes, folders by display name only, and no `platform_ref`, `file_ref`, `sort_path` or file names (FR-051, research R10); implement; update `docs/export-format.md` with "Album" and "Track"
- [ ] T067 [P] Erase: library erase removes music tables and kept covers and releases every grant/bookmark; test in `shared/src/commonTest/kotlin/app/metime/core/erase/`
- [ ] T068 [P] No-network tests on both platforms add and play the fixture album with network blocked (SC-007)
- [ ] T069 [P] Log/diagnostics check: a test scans the fixture folder with logging captured and asserts no fixture title, artist, file name, path or `PRIVATE-MARKER` appears (FR-050, Constitution X)
- [ ] T070 [P] Performance: a JVM test merges a synthetic 1,000-file listing and 40 batches under the R11 budget; Android benchmark or manual timing on the Pixel 7 with the copied SD folders (SC-005)
- [ ] T071 [P] Accessibility: album card and screen labels (title, artist, year, tracks, length; "Track 3 of 12"), Dynamic Type/font scale, RTL tag text (Arabic album from the card) on both platforms
- [ ] T072 [P] Insights: album listening time appears under Audio; tests in `shared/src/commonTest/kotlin/app/metime/core/insights/`
- [ ] T073 Docs: `docs/architecture.md` (local music section: who owns what, scans, scopes), `docs/store-privacy.md` (folder access, no upload), `docs/REVIEW_INVARIANTS.md` if a new invariant (no names from file names; allow-listed tags only)
- [ ] T073a iOS, with its music screens: the artist's photo credit on the album's screen (FR-014b), the music or audio icon on the card (FR-020a; `Source-music` and `Source-audio` are in the asset catalog) and the track's artist on the lock screen
- [ ] T074 Check `CLEANUP.md` and this feature's touched areas; fix matching items (memory: fix review findings as you go)
- [ ] T075 Run `./gradlew :shared:allTests detekt ktlintCheck :androidApp:testDebugUnitTest :androidApp:verifyRoborazziDebug :androidApp:lintDebug`, `ANDROID_SERIAL=emulator-5554 ./gradlew :androidApp:connectedDebugAndroidTest` (also at 320×640 dp), iOS tests, `swiftlint --strict`, `scripts/check-no-secrets.sh`
- [ ] T076 Code review with the code-reviewer agent against `docs/REVIEW_INVARIANTS.md`; fix every medium or higher finding
- [ ] T077 Manual quickstart.md steps 1–8 with the owner's SD card folders on the Pixel 7 and the iPhone simulator; record results in this file
- [ ] T078 Turn `supportsMusicFolders` on for release builds on both platforms (T001) once T075–T077 pass
- [ ] T079 Music player controls laid out like Spotify's (owner's request with a screenshot, 2026-12-24; not started): one row, left to right, with shuffle, previous track, a large round play/pause in the middle, next track and repeat; above it the progress bar with the time played on the left and the track's length on the right. No back 15 s or forward 30 s for music (podcast episodes keep them). Shuffle and repeat are new: their rules (what they apply to, whether they're remembered, how they work with "Play next automatically") go in spec.md first
- [ ] T080 No "Mark as finished" for music, neither tracks nor albums (owner's request, 2026-12-24: music is something you listen to many times; not started): remove it from the player when music plays and from a music album's card menu in the Library (and its screen reader actions), and don't build it for tracks elsewhere. Folders shown as audio rather than music (FR-020a) and podcast episodes keep it. Decide in spec.md first what an album already marked finished becomes, and whether music still shows as in progress. Update what expects a finished state for music: FR-030, FR-032, the user stories and success criteria in spec.md, `markTrack` in contracts/local-music-api.md, and open tasks such as T039 and T046
- [ ] T081 Lock screen player shows a simple version of MeTime's icon in its top left corner, as Spotify's does (owner's request with a screenshot, 2026-12-24; not started): a one-colour, transparent icon that's recognisable at that size. Today `PlaybackService` sets `notification_player` (a card with a play button) as the media notification's small icon; replace it with the app icon's swirl, adapted from `ic_launcher_monochrome` (cropped to fill 24 dp, lines thick enough; check Media3's current recommendation first), so the notification shade and status bar show it too, for podcast episodes as well as music. Check it on the Pixel's lock screen

---

## Dependencies

- Phase 1 → Phase 2 → US1 → US2; US3 and US4 need US1 (scanning) and can run in parallel with US2.
- Within each story: core tests → core → Android and iOS in parallel → UI tests.
- Polish after the stories it touches; T078 last.

## Parallel examples

- Phase 2: T011, T012 together; then T015 while T006–T009 are written.
- US1: T020, T021, T022 together; then T026–T028 (Android) alongside T033–T035 (iOS).
- US2: T039, T040, T041 together; T044–T046 alongside T048–T050.
- US4: T063 alongside T064.

## Implementation strategy

1. **MVP**: Phases 1–3 (albums appear with tags and covers on both platforms).
2. Add US2 (playing): the feature is useful end to end.
3. US3, then US4, then Polish; T078 turns it on.
