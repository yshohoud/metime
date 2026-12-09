# Quickstart: validating playlists

How to check the feature works end to end. Rules live in
[contracts/playlists-api.md](./contracts/playlists-api.md) and [data-model.md](./data-model.md);
this guide only says what to run and what to expect. Android comes first (spec Clarifications); the
iOS section applies once its phase is built.

## Prerequisites

- Tools from `CLAUDE.md`; an Android emulator (`emulator-5554`) for instrumented tests.
- Test content without the network: the debug `FakeFeedServer` (feature 005) for a show with a
  short audio episode, a video episode and a post; the embed viewer's test page for a "YouTube"
  item that ends after 3 seconds (004 test harness); an article saved as a link.
- On a device, for manual checks: a short public YouTube video, a podcast with short episodes, and
  an article.

## Automated checks

```bash
./gradlew :shared:jvmTest :shared:allTests   # rules, queue, migration 3→4, export, inbox
./gradlew detekt ktlintCheck
./gradlew :androidApp:testDebugUnitTest :androidApp:verifyRoborazziDebug
./gradlew :androidApp:connectedDebugAndroidTest   # on emulator-5554
# iOS phase:
(cd iosApp && xcodegen) && swiftlint --strict
xcodebuild -project iosApp/MeTime.xcodeproj -scheme MeTime \
  -destination 'platform=iOS Simulator,name=iPhone 17' test
```

Expected: all pass. Core tests cover: names (empty, 100/101 characters, taken ignoring case), add
(end, already there, 5,000 limit, show refused), move and remove (dense positions, Undo to the same
place), visibility after deleting and restoring a Library item and a show, `PlaylistQueue` (resume
place, first unfinished, skipping finished, from the beginning, Previous at 5 s, unplayable passed
over, last item, reorder and removal during play), `FeedMerge` keeping an episode that's in a
playlist, migration 3→4 with `library-v1..v3.db`, the export's `entries`, and an inbox entry's
`playlistIds` applied on drain.

## Scenarios (Android first, then iOS)

| # | Do | Expect | Spec |
|---|----|--------|------|
| 1 | Library card → Add to playlist → New playlist "Weekend"; add two more items | Playlists tab: "Weekend", 3 items, first item's picture; open it: order added | US1, FR-001, FR-010 |
| 2 | Add an item already in "Weekend" | "Already in Weekend"; still 3 items | FR-011 |
| 3 | Show screen → episode → Add to playlist → "Weekend" | Episode at the end of "Weekend"; a show card offers no "Add to playlist" | FR-014 |
| 4 | With "Open items in their source app" off, play "Weekend" with: 3-second test video, short audio episode, article | Video plays in MeTime; episode starts by itself within 3 s; then the article opens in MeTime with "3 of 3" and Next; Next ends the play-through | US2, FR-042, FR-045 |
| 4a | Turn on "Open items in their source app" (YouTube app installed); play "Weekend" | The video opens in the YouTube app; back in MeTime, the playlist shows it with Next; Next starts the episode | Clarifications, FR-041 |
| 5 | Lock the screen while the audio episode plays, before the article | Audio continues; notification shows next/previous; at the article: "Up next: <title>" paused; unlock and play: the article opens | FR-047 |
| 6 | Mark the episode finished; tap Play | Starts at the first unfinished entry, passing the finished one; "Play from the beginning" plays all | Clarifications, FR-040 |
| 7 | Drag the last entry to the top; with TalkBack, use "Move down" | Order changes at once and survives a restart | US4, FR-030 |
| 8 | Remove an entry, then Undo | Back in the same place; the item is still in the Library | FR-031 |
| 9 | Delete a Library item that's in "Weekend", then Undo | Gone from the playlist, then back in place | FR-032 |
| 10 | Rename "Weekend"; delete another playlist, then Undo | New name everywhere; deleted playlist returns with its order; no Library item removed | US5, FR-003 |
| 11 | Share a page from Chrome → tap "Add to playlist" → "Weekend" | Item in the Library and at the end of "Weekend"; back in Chrome | US3, FR-020, FR-021 |
| 12 | Share another page and don't touch the card | Card closes by itself; item in no playlist | FR-012, SC-003 |
| 13 | Airplane mode: create a playlist, add, reorder, remove | All work; only playing network items fails, passed over with a message | SC-007, FR-046 |
| 14 | Export the library | `playlists[].entries` lists items and episodes in order; `itemIds` still present | FR-050 |
| 15 | TalkBack / VoiceOver, largest text, dark mode, RTL, tablet on every new screen | Everything labelled and usable; audits pass | FR-051, SC-008 |

## Performance check

Generate a library with a 1,000-entry playlist (`./gradlew :shared:generateSampleLibrary`, extended
with playlists): opening it and scrolling show no jank on a mid-range device; moving an entry takes
effect at once (SC-005).
