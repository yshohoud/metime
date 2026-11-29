# Quickstart: validating the Library screen

How to check the feature works end to end. Contracts: [library-feed-api.md](./contracts/library-feed-api.md);
display model: [data-model.md](./data-model.md). Commands are in `CLAUDE.md`.

## Prerequisites

- Feature 001 merged (core, theme, Settings, debug menu, benchmark module).
- Debug build on an Android emulator (API 29+) and an iOS simulator (iPhone 17 and an iPad).
- The regenerated sample library (research.md R12): Settings → Debug menu → Load sample library.

## 1. Every item, newest first (User Story 1, FR-001–FR-008)

1. Load the sample library and open the Library.
2. **Expected**: cards in one column on a phone, newest first; each card shows picture (or kind
   placeholder), length badge, source icon and title, and "Kind · Saved …"; in-progress cards
   have a progress bar, finished cards a finished mark; items with notes show the notes mark;
   unavailable items are dimmed and labelled.
3. Tap an unavailable card. **Expected**: a dialog explains why. Tap an available card.
   **Expected**: nothing happens (FR-013).
4. Erase all data (Settings → Your data). **Expected**: the Library shows feature 001's empty
   state.

Automated: core `LibraryFeedTest` (order, ties, every item once, display values), Android
`LibraryScreenTest`, iOS `LibraryUITests`.

## 2. Large library, smooth and in place (User Story 2, SC-001, SC-002)

1. With the sample library, open the Library. **Expected**: first cards within 1 s.
2. Fling to the bottom and back. **Expected**: no stutter; cards never shift as pictures load.
3. Scroll halfway, switch to Playlists and back. **Expected**: same position.
4. From the Debug menu, add an item while the Library is open (debug "Add sample item").
   **Expected**: it appears at the top without moving what you're looking at.

Automated: Android `LibraryScrollBenchmark` (`./gradlew :benchmark:connectedBenchmarkAndroidTest`),
iOS `LibraryPerformanceTests` (scroll hitch and time-to-first-page signposts).

## 3. Looks great and works for everyone (User Story 3, SC-004, SC-006)

1. Light and dark; largest text size; right-to-left (Arabic or Hebrew pseudo-language); a screen
   reader (TalkBack, VoiceOver); reduced motion; tablet in both orientations.
2. **Expected**: titles wrap and stay readable; each card is read as one item in the contract's
   order; RTL mirrors the layout and right-to-left titles read correctly; more columns on tablets;
   no colour fades with reduced motion; every card's text meets AA.
3. Design review against the Design references (YouTube, Apple Podcasts/Pocket Casts, Pocket,
   Apple TV/Netflix) and feature 001's references; record in `docs/design-reviews.md`.

Automated: accessibility audits and checks on the Library (both platforms), Roborazzi and iOS
snapshot tests of cards (every kind and state, light/dark, largest text, RTL, phone/tablet).

## 4. Pictures, cache and privacy (FR-009, FR-009a, FR-018, SC-005)

1. Turn both privacy settings off. With a library whose items have no pictures, walk the Library.
   **Expected**: no network requests (no-network tests).
2. With items whose pictures point at the local test server, scroll. **Expected**: only those
   picture addresses are requested; no cookies or identifying headers; only cards on or near the
   screen request pictures.
3. Go offline and reopen the Library. **Expected**: pictures already seen still show.
4. Settings → Storage. **Expected**: the total includes the picture cache. Erase all data.
   **Expected**: the picture and colour caches are gone.

Automated: core `CardColorsTest`, Android `LibraryPicturesTest` (MockWebServer), iOS
`LibraryPicturesUITests` (local test server), the no-network tests from feature 001, and
`EraseServiceTest` extended to the new cache folders.
