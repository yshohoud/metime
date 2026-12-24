# Implementation Plan: Music albums from local folders

**Branch**: `007-local-audio-albums` | **Date**: 2026-12-20 | **Spec**: [spec.md](./spec.md)

**Input**: Feature specification from `/specs/007-local-audio-albums/spec.md`

## Summary

A picked folder of music becomes albums in the Library. An album is a `content_item` of the new
kind `album` with `music_album` details and `music_track` rows, and picked folders live in
`music_folder` (schema 5 → 6, additive; research R1). The shared core owns every rule: grouping
tracks into albums by their tags only, names and placeholders, order, dates and genres
(`AlbumGrouping`, `TagValues`, `TagText`; R2, R8), planning and merging scans incrementally
(`AlbumMerge`, R3), folder access states, and a music rule set for `ListeningSession` where
listening never marks anything finished (R7). Each app adds thin adapters: the platform folder
picker with lasting scoped access (Android SAF tree grants, iOS bookmarks; R4), a folder walker (R5),
an allow-listed tag and cover reader (Android Media3 `MetadataRetriever`, iOS `AVURLAsset`; R6), and
album playback in the existing player with next/previous track (Media3 playlists, `AVQueuePlayer`;
R7). Both platforms ship in this feature.

## Technical Context

**Language/Version**: Kotlin 2.4 (shared core and Android), Swift 6 strict concurrency (iOS), as in
features 001–006

**Primary Dependencies** (new in this feature):

- Android: `androidx.media3:media3-inspector` (same 1.11.1 as the other Media3 modules) for
  `MetadataRetriever` (R6).
- iOS: none (system `AVFoundation`, `MediaPlayer`, `UniformTypeIdentifiers`).
- Shared: none.

**Storage**: library schema 6 ([data-model.md](./data-model.md)); kept covers through the existing
`KeptPictures`; platform references (tree URIs, bookmarks) in `music_folder`

**Testing**: test-first in the core (`kotlin.test`, JVM and iOS simulator): `AlbumGrouping`,
`TagValues`, `TagText`, `AlbumMerge` (incremental batches, removals only after a complete scan,
progress kept, skipped counts, access changes), music `ListeningSession` rules, `PlaylistQueue`
expanding an album, migration 5 → 6 with all fixtures, export additions. Apps: generated fixture audio
(R12); Android Compose instrumented tests and Roborazzi; iOS Swift Testing for the tag reader and
security scopes, XCUITest for add, album screen, play, next track, unreachable; no-network tests with
an album.

**Target Platform**: iOS/iPadOS 26+, Android 13+ (API 33), phones and tablets

**Project Type**: Mobile app (two native apps, shared Kotlin Multiplatform core)

**Performance Goals**: album of ≤ 30 tracks in the Library ≤ 5 s after picking (US1.2); 900-file
card listed ≤ 10 s and read ≤ 2 min, UI responsive throughout (SC-005); play ≤ 1 s; next track gap
≤ 1 s (SC-004); a rescan with no changes is a listing only; Library smoothness unchanged (one
primary-key join for album rows)

**Constraints**: names only from tags (FR-010); tags by allow-list only (FR-016); no file ever
changed (FR-043); no network; no names, paths or tag text in logs (FR-050); scoped folder access only

**Scale/Scope**: 3 new tables, 1 new column; ~8 core classes; per app: picker and access, walker,
tag reader, album card treatment, album screen, player queue changes, "reading" banner, re-pick
prompt; collections up to ~10,000 tracks

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-checked after Phase 1 design.*

| Principle / Rule | How this plan complies | Status |
|------------------|------------------------|--------|
| **I. Local-First** | Albums, tracks, progress and covers live in the library; local music plays offline; no account. | ✅ |
| **II. Capture** | Not a share flow; adding a folder writes nothing until the core merges a batch in one transaction, and a failed scan leaves earlier albums intact. | ✅ |
| **III. Privacy** | No network at all; files, names and paths never leave the device (FR-050); only allow-listed tags are read, so purchase and account tags are never touched (FR-016); export carries no references or files (R10); privacy manifest reason 3B52.1 declared. | ✅ |
| **IV. Parity** | Both platforms in this feature; all rules in the core with shared tests; format differences reported the same way. | ✅ |
| **V. Test-First** | Every core rule written as a failing test first; migration 5→6 tested with fixtures; fixture audio generated, never the owner's music. | ✅ |
| **VI. Insights** | Listening time measured by MeTime's player, recorded on the album with `track_id`; no "finished" by listening for music (owner's rule); no nudges. | ✅ |
| **VII. Contract-First** | No server API. Internal contracts first: [local-music-api](./contracts/local-music-api.md), [folder-scan](./contracts/folder-scan.md). | ✅ (N/A for sync) |
| **VIII. Separation** | UI forwards actions; `Music`, `AlbumGrouping`, `AlbumMerge`, `ListeningSession` own rules; repositories own SQL; picker, walker, tag reader and players are adapters with fakes. | ✅ |
| **IX. Traceability** | Tasks cite FR/SC/R ids; deterministic generated fixtures. | ✅ |
| **X. Security** | Least-privilege scoped access (SAF tree grants, security-scoped bookmarks), no broad storage permission; tag text untrusted and cleaned (R8); oversized pictures ignored; no references in logs. | ✅ |
| **XI. Errors** | Typed outcomes (unreachable, revoked, can't play here, can't read, storage); only named exceptions caught in adapters; every failure has a plain message and a next step (choose the folder again). | ✅ |
| **Local folders rule** | Files referenced in place, never copied, moved, renamed or deleted; embedded metadata read; added and removed files picked up; removing an album asks first and never touches files. | ✅ |
| **Data durability** | Additive migration, backup before migrating, fixtures v1–v5 → v6, a v6 fixture added. | ✅ |
| **Performance** | Background, incremental scans in small batches (R3, R11). | ✅ |
| **UX** | System pickers, system media controls with next/previous; album card as a collection; placeholders instead of invented names; Dynamic Type, screen readers, RTL tag text. | ✅ |
| **Simplicity** | One new artifact (`media3-inspector`, Google's recommended metadata reader); no new service. | ✅ |
| **Workflow** | Feature branch, code-reviewer pass, CLEANUP items in touched areas fixed. | ✅ |

**Result**: Pass, no deviations. Post-design re-check: still passes.

## Architecture

```text
 Add item ─► "Add music from a folder" ─► system picker ─► FolderAccess (grant / bookmark)
                                                            │ Music.addFolder(platformRef)
                                                            ▼
 triggers: added · album opened · app foreground (≤ 1 per 5 min per folder; never in background)
 app (background):  FolderWalker ── ListedFile pages ──► core Music.listing ──► fileRefs to read
                    TagReader (allow-list) ── ReadFile batches (≤ 25) ──► core Music.tags
 core:              TagText/TagValues ─► AlbumGrouping ─► AlbumMerge (one transaction per batch)
                    content_item(kind=album) · music_album · music_track · KeptPictures cover
                    Music.finishScan(complete) ─► remove gone tracks; access states ─► availability

 Library ─► album card (cover, title, artist, year, N tracks, length) ─► album screen (Music.album)
 Play ─► Listening.playAlbum ─► PlayPlan.LocalAlbum ─► app player
        Android: Media3 setMediaItems(content:// tree docs), prev/next buttons for music
        iOS: AVQueuePlayer (current + next), folder scope held while queued
        facts ─► ListeningSession (music rules: never finished by listening; end → progress 0)
```

## Project Structure

### Documentation (this feature)

```text
specs/007-local-audio-albums/
├── spec.md
├── plan.md              # this file
├── research.md          # R1–R13
├── data-model.md
├── quickstart.md
├── contracts/
│   ├── local-music-api.md
│   └── folder-scan.md
├── checklists/requirements.md
└── tasks.md             # /speckit-tasks
```

### Source Code

```text
shared/src/commonMain/kotlin/app/metime/core/music/
    Music.kt               # AppCore.music: folders, scans, album screen
    MusicModel.kt          # MusicFolder, Album, Track, TrackTags, ListedFile, ReadFile, placeholders
    AlbumGrouping.kt       # R2 (pure)
    TagValues.kt           # numbers, dates, genres (pure)
    TagText.kt             # R8 cleaning (pure)
    AlbumMerge.kt          # R3 incremental merge (pure plan + repository apply)
    MusicRepository.kt     # SQL
shared/src/commonMain/kotlin/app/metime/core/listen/    # PlayPlan.LocalAlbum, music rules, nextTrack
shared/src/commonMain/kotlin/app/metime/core/playlists/ # album entries expand to tracks
shared/src/commonMain/kotlin/app/metime/core/feed/      # album rows, filters (Audio)
shared/src/commonMain/kotlin/app/metime/core/export/    # Album, Track
shared/src/commonMain/sqldelight/app/metime/db/         # MusicFolder.sq, MusicAlbum.sq, MusicTrack.sq, 5.sqm
shared/src/commonTest/...                               # tests first; fixtures/library-v6.db

androidApp/src/main/kotlin/app/metime/android/music/
    FolderAccess.kt  FolderWalker.kt  TagReader.kt  MusicScanRunner.kt
    AlbumScreen.kt   AddMusicEntry.kt
androidApp/src/main/kotlin/app/metime/android/player/   # music queue, button preferences
iosApp/MeTime/Music/
    FolderAccess.swift  SecurityScope.swift  FolderWalker.swift  TagReader.swift
    MusicScanRunner.swift  AlbumView.swift
iosApp/MeTime/Player/                                   # AVQueuePlayer album queue, remote commands
iosApp/MeTime/PrivacyInfo.xcprivacy                     # 3B52.1
scripts/make-music-fixtures.sh                          # fixture audio (ffmpeg)
docs/export-format.md, docs/architecture.md, docs/store-privacy.md
```

**Structure Decision**: same layout as features 005 and 006: a new `music` package in the core, a
`music` folder per app, and small changes to `listen`, `playlists`, `feed` and `export`.

## Complexity Tracking

No constitution deviations to justify.
