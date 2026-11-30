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
