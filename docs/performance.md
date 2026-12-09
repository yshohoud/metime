# Performance measurements

Targets come from the feature specs. Numbers are only meaningful on the reference devices (a recent
mid-range phone); emulator and simulator numbers below show the tests work and give a rough picture.

## Library (feature 002: SC-001, SC-002)

| Measure | Target | How |
|---------|--------|-----|
| Time to first cards with 10,000 items | ≤ 1 s | Android `LibraryScrollBenchmark` (`LibraryFirstPageFirstMs`, trace section `LibraryFirstPage`); iOS `LibraryPerformanceTests.testTimeToFirstCards` (signpost `LibraryFirstPage`) |
| Dropped frames while scrolling | ≤ 1 % | Android `LibraryScrollBenchmark` (`frameOverrunMs` above 0); iOS `LibraryPerformanceTests.testScrollingTheSampleLibrary` (scroll hitch metric) |

Both use the 10,000-item sample library with its bundled pictures.

### 2026-11-29, emulator and simulator (not reference devices)

| Platform | First cards | Frames over deadline |
|----------|-------------|----------------------|
| Android emulator (Pixel, API 33, Apple-silicon host), benchmark build, partial compilation | median 42 ms (30–63) | 8–22 % per iteration; 5–18 % with full compilation, so dominated by emulator noise |
| iOS simulator (iPhone 17), debug build | 30 ms average | scroll-and-decelerate duration 2.57 s (baseline only) |

What these measure: Android's trace runs from the Library's first composition to its first cards
(the app's own startup isn't included; the startup benchmark covers it); iOS's signpost runs from
the first read to the data being set (not the first drawn frame), in a Debug build. Both understate
"1 s from opening the Library" a little; for T038, also measure from opening the app to the first
drawn card on a reference device.

First cards are well inside the target. Frame drops can't be judged on the emulator: run
`./gradlew :benchmark:connectedBenchmarkAndroidTest` and the iOS performance tests on reference
devices before release (T038). Likely tuning, if real devices miss: a baseline profile (CLEANUP.md),
less work per new picture (colour sampling, see CLEANUP.md), smaller decode sizes.

## Podcasts and blogs (feature 005: plan Performance Goals, SC-003)

| Measure | Target | How |
|---------|--------|-----|
| Read and save a 15 MB feed (3,000 episodes; the show keeps the newest 1,000) | ≤ 2 s on a mid-range phone | `FeedPerformanceTest` (shared, JVM): times `FeedParser.read`, `Shows.add` and a later check that merges 10 new episodes |
| Scrolling a 1,000-episode show | no visible stutter (SC-003) | by hand on reference devices (T075): the episode list is a lazy list paged 50 at a time on both apps |

### 2026-12-05, JVM on an Apple-silicon Mac (not a reference device)

| Step | Time |
|------|------|
| Parse the 15 MB feed | 444 ms |
| Add (fetch from the test table, parse, save 1,000 episodes) | 423 ms |
| Later check (parse, merge, 10 added, 10 dropped) | 346 ms |

A mid-range phone is several times slower than this machine, so the 2 s budget needs checking on
one; the test fails above 10 s so a regression shows on CI. The largest real feed in the fixtures
(`feeds/real/substack-noahpinion.xml`, 784 KB) is well inside both.

## Playlists (feature 006: SC-005)

Test: `SampleLibraryTest.manyAndLongPlaylistsStayQuick`. It uses the sample library: 1,000 items,
300 playlists, and an "Everything" playlist with every item in it. Each read runs off the main
thread, so these times are how long it takes to show something, not jank.

### 2026-12-08, JVM on an Apple-silicon Mac (not a reference device)

| Step | Time |
|------|------|
| List the 300 playlists (the Playlists tab) | 14 ms |
| One page of 100 entries (average of 10) | 9 ms |
| Move the first entry of 1,000 to the end | 11 ms |

A page used to take 65 ms, because each entry was classified with its own queries. It is now
classified from the rows the page has already read. The test fails above 1 s, so a regression
shows on CI. Scrolling on a phone and the time for a move to show are checked in the T065 run
(`./gradlew :shared:generateSampleLibrary`, then load the sample in debug settings).
