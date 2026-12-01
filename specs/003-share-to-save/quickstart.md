# Quickstart: validating Save from other apps, and delete items

**Feature**: [spec.md](./spec.md) | **Plan**: [plan.md](./plan.md)

How to prove the feature works end to end. Contracts and the data model hold the details; this
is the run guide.

## Prerequisites

As in `CLAUDE.md` (JDK 21, Android SDK, Xcode 26+, `./scripts/fetch-sentry.sh` once), plus:

- an Android emulator or phone (API 29+) and an iOS 26 simulator or iPhone/iPad;
- for the app matrix (scenario 7): real devices with current store versions of YouTube,
  Facebook, Instagram, TikTok, X and Spotify, signed in, and the default browsers.

## Automated checks

```bash
./gradlew :shared:allTests                           # capture, parsing, recognition, lookup parsing, delete, migration fixtures
./gradlew detekt ktlintCheck
./gradlew :androidApp:connectedDebugAndroidTest      # share intents, delete/undo, lookups (MockWebServer), no-network
./gradlew :androidApp:verifyRoborazziDebug           # failure card, Library with deleted items gone
(cd iosApp && xcodegen)
xcodebuild -project iosApp/MeTime.xcodeproj -scheme MeTime \
  -destination 'platform=iOS Simulator,name=iPhone 17' test   # extension model, Safari share UI test, delete/undo
swiftlint --strict
```

All must pass; the migration fixture test must upgrade `library-v1.db` with every row intact.

## Manual scenarios

1. **Online save, details without opening MeTime** (US1, SC-001, SC-002, SC-004). Online,
   MeTime closed. In the browser, Share → MeTime: "Saved to MeTime" within a second, no buttons,
   back in the browser. Share a YouTube video the same way. Wait 10 s, then open MeTime: both
   items are at the top with their title and picture. On iOS, check the YouTube request was a
   background download to `youtube.com/oembed` (proxy log).
2. **Offline save** (US2, SC-001, SC-005). Airplane mode on. Share from the browser: confirmed
   the same way. Open MeTime: the item is first, titled with the page title or a readable
   address, with a link placeholder. Airplane mode off: title and picture fill in within a minute
   with MeTime open, or later in the background with it closed.
2a. **Restricted sources get pictures** (FR-015, FR-017a, SC-004). Share a public Instagram reel,
   a Facebook video, an X post with a photo and a Threads post. Within 10 s each card has a title
   and, in most cases, a picture. In debug builds, Settings → debug "Last capture" shows which
   step (sharing app, embed page, system preview, own page) gave the picture. Repeat on both
   platforms and note the differences in the app matrix.
3. **Library open in split view** (US3 scenario 2). iPad or Android tablet with MeTime and a
   browser side by side; share from the browser: the card appears at the top without a refresh.
4. **Duplicates** (US5). Save a YouTube video by `youtube.com/watch?v=…`, then share its
   `youtu.be/…` link: "Item was already in MeTime", one item, moved to the top. Share a TikTok
   `vm.tiktok.com` link of a video already saved by full address: two cards briefly, merged into
   one after the lookup.
5. **Nothing to save** (FR-004). Share plain text with no link (Notes/Keep): the failure card
   explains, no item is created.
6. **Delete and undo** (US6). Long press (Android) or touch and hold (iOS) a card → Delete: card
   gone, Undo offered. Undo: it's back in place with its progress. Delete again and let the offer
   end; restart: still gone. Share its link again: a new item. With TalkBack/VoiceOver, delete
   through the item's actions and undo.
7. **App matrix** (US4, SC-009, SC-009a). On each platform, from each app in User Story 4's table,
   share the listed content and record in the table below: saved?, source, kind, sharing app and
   basis (Settings → debug "Last capture" in debug builds shows these), what the app sent
   (debug log of the `SharePayload` shape, without content). Repeat each share once for the
   duplicate notice.

   Also record whether the app handed over a preview picture, and which step gave the card's
   picture.

   | App | Android: saved / source / kind / app (basis) / picture step | iOS: saved / source / kind / app (basis) / picture step |
   |-----|-------------------------------------------------------------|---------------------------------------------------------|
   | YouTube | | |
   | Facebook | | |
   | Instagram | | |
   | TikTok | | |
   | X | | |
   | Spotify | | |
   | Browser | | |

8. **Privacy** (SC-007). With crash reports and diagnostics off, run a share through a logging
   proxy: the only requests are the ones in [contracts/details-lookup.md](./contracts/details-lookup.md),
   with no cookies, referrer or identifiers.
9. **Accessibility** (SC-008). Largest text size, dark mode, right-to-left language: the
   confirmation and failure card are fully readable and announced; Delete and Undo are reachable
   by screen reader.
10. **Upgrade** (R9). Install the previous build with the sample library, upgrade to this build:
    every item is still there, and sharing a link of an existing sample item says it was already
    in MeTime.
