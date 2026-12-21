# Quickstart: validating music albums from local folders

## Automated

```bash
./scripts/make-music-fixtures.sh            # regenerate tagged fixture audio (needs ffmpeg); output is committed
./gradlew :shared:jvmTest                   # grouping, tags, merge, music listening rules, migration 5→6
./gradlew :shared:allTests                  # same on the iOS simulator
ANDROID_SERIAL=emulator-5554 ./gradlew :androidApp:connectedDebugAndroidTest   # album card, screen, play, unreachable
xcodebuild -project iosApp/MeTime.xcodeproj -scheme MeTime -destination 'platform=iOS Simulator,name=iPhone 17' test
```

Expected: all pass; the no-network tests pass with an album added and played (SC-007).

## Manual, with the owner's SD card

1. **Android (Pixel 7)**: copy two artist folders from the card to the phone's Music folder (or use
   a card reader). Add item → Add music from a folder → pick the artist folder. Every album appears
   with its cover, title, artist, year, track count and length from the tags (spec US1, SC-002/3).
2. **iPhone simulator**: drag the same folders into the simulator's Files (On My iPhone), then add
   them the same way.
3. Open "A Momentary Lapse of Reason", Play; let track 1 end: track 2 follows; lock: lock-screen
   shows title, Pink Floyd, the album and cover, with next/previous (US2).
4. Play the last track to its end: nothing is marked finished; "Play" starts at track 1 (SC-009).
5. Add "Best Of" (Umm Kulthum): placeholder cover, tracks after numbered ones in a stable order,
   titles from tags (US4). Add "Black Ice": on iPhone it isn't added and MeTime says none of its
   files can play here.
6. Android with a card reader: remove the card → album says "Can't find this album's music";
   reinsert → it plays again with its progress (US3, SC-006).
7. Delete an album: confirmation says the files stay; the files are unchanged.
8. Export: albums and tracks are there with progress; no file names, paths or account details
   (grep the export for "@" and for ".mp3").
