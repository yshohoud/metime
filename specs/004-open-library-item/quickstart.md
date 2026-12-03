# Quickstart: validating "Open items from the Library"

**Feature**: [spec.md](./spec.md) | **Plan**: [plan.md](./plan.md)

## Prerequisites

Same as feature 003 (`CLAUDE.md` Commands): JDK 21, Android SDK, Xcode 26+, an emulator and an
iPhone simulator, `./scripts/fetch-sentry.sh` run once. Real devices for the app matrix (step 5).

## 1. Automated checks

```bash
./gradlew :shared:allTests                       # profiles, opener, sessions, bridge, mark finished
./gradlew detekt ktlintCheck
./gradlew :androidApp:testDebugUnitTest          # declarations test (<queries> vs profiles)
./gradlew :androidApp:verifyRoborazziDebug       # card menu, viewer error and fallback states
./gradlew :androidApp:connectedDebugAndroidTest  # tap → custom tab intent, embed viewer with the fake player
xcodebuild -project iosApp/MeTime.xcodeproj -scheme MeTime \
  -destination 'platform=iOS Simulator,name=iPhone 17' test   # declarations, viewers, XCUITest
swiftlint --strict
```

Expected: all pass; the no-network tests show no request until an item is opened (FR-054, SC-006).

## 2. Web link (User Story 1)

1. Save an article (share from a browser). Tap its card: the in-app browser shows the page within
   1 s (SC-001).
2. Follow a link, then "Open in browser" (iOS: share button → Open in browser; Android: menu →
   Open in <browser>): the followed page opens in the default browser.
3. Close: the Library is at the same scroll position (FR-005).
4. Stay on a page ≥ 10 s, close: the item is in progress; open another for 3 s: still unplayed
   (FR-042). Export: `opened` and `time_spent` (estimated) events (FR-004).
5. Card menu → Mark as finished → finished mark; → Mark as not finished → mark gone (FR-040).
6. Airplane mode, tap: the in-app browser's own offline page with retry (scenario 1.6).

## 3. Open in <app> (FR-012)

With Instagram, TikTok and X installed: open a saved item from each → menu/share → "Open in
Instagram" (TikTok, X) opens the same post in the app. Uninstall one: the option disappears
(scenario 1.11).

## 4. YouTube (User Story 2)

1. Tap a saved video: plays in MeTime within 3 s (SC-002). Shorts show tall.
2. Stop at 1:30, close: card progress bar. Reopen: continues within 5 s of 1:30 (SC-004). Force
   quit during play, reopen: within 10 s of where it was (FR-022).
3. Play to the end: finished. Reopen: plays from the start, in progress again.
4. Lock the screen while playing: pauses (FR-024). No picture in picture.
5. A video whose owner blocks embedding: message + Open in YouTube + Open in browser (scenario 2.6).
6. **Identification check**: on a device of each platform, confirm the player plays with the
   `https://<app id>` base address and `origin`, in debug and release builds; note whether it
   fails with error 153 without them. Record the result in research R4. Check that nothing of
   MeTime's sits over the player.

## 5. Facebook (User Story 3)

1. Public post and public reel: show / play in place within 3 s.
2. Friends-only post: "can't be shown here" with Open in MeTime's browser first; sign in there;
   the post shows. Open another such post: still signed in (scenario 3.4).
3. Tap a link inside a post: opens in the in-app browser (FR-031).
4. Record the plugin's behavior (height, timing) for public, private and removed posts as
   fixtures for the core bridge tests (research R5).

## 6. Privacy and logs

- Proxy (e.g. mitmproxy on a test device): browse the Library → no YouTube or Facebook requests;
  open a video → only YouTube's hosts and the addresses its player loads, with nothing added by
  MeTime but the app identification; open a Facebook post → no cookies sent from that viewer.
  Card pictures (invariant 20) are the only requests while browsing.
- Logs and Sentry breadcrumbs contain viewer kinds and error kinds only (FR-053).

## 7. Accessibility

VoiceOver and TalkBack: the card's Open, Mark as finished, Delete actions; viewer controls
labelled; largest text size; dark mode contrast (SC-008).
