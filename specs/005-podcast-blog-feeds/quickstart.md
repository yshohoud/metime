# Quickstart: validating podcasts and blogs

How to check the feature works end to end. Details live in [contracts/](./contracts/) and
[data-model.md](./data-model.md); this guide only says what to run and what to expect.

## Prerequisites

- Tools from `CLAUDE.md` (JDK 21, Xcode 26+, xcodegen, swiftlint); `./scripts/fetch-sentry.sh` run once.
- A local fake feed server for UI tests: the debug-only `FakeFeedServer` (both apps' test targets)
  serves the fixtures in `shared/src/commonTest/resources/feeds/` over the loopback address the debug
  builds allow, with optional Basic/Digest challenges, ETag/304 support, redirects and slow or
  truncated bodies.
- For manual checks on a device: a few real public feeds (a large podcast with 1,000+ episodes, an
  Atom blog, an RSS blog with only summaries) and one private feed with a username and password (any
  web server with Basic auth over https).

## Automated checks

```bash
./gradlew :shared:jvmTest            # parser, merge, sanitizer, auth headers, sessions, migration 2→3
./gradlew :shared:allTests           # the same on the iOS simulator
./gradlew detekt ktlintCheck
(cd iosApp && xcodegen) && swiftlint --strict
xcodebuild -project iosApp/MeTime.xcodeproj -scheme MeTime \
  -destination 'platform=iOS Simulator,name=iPhone 17' test
# Android phase (User Story 6):
./gradlew :androidApp:verifyRoborazziDebug :androidApp:connectedDebugAndroidTest
```

Expected: all pass. `FeedParserTest` covers the 50-feed fixture set (SC-002, SC-009: the same
fixtures produce identical `ParsedFeed`s on JVM and iOS). `MigrationFixturesTest` migrates the v1
and v2 fixtures to v3 with every row intact. `NoNetworkTrafficTest` / `NoNetworkUITests` show only
the requests in contracts/feed-fetch.md for a library with one show.

## Scenarios (iOS first, then the same on Android)

| # | Do | Expect | Spec |
|---|----|--------|------|
| 1 | Library → Add podcast or blog → paste a public podcast feed | Within 5 s one show at the top: artwork, "Podcast", episode count, "1 new" | US1.1–1.2, FR-033 |
| 2 | Tap the show | Show's screen at once: artwork, title, author, description, episodes newest first with date, length, state | US1.3, SC-003 |
| 3 | Play the third episode; lock the phone; pause from the lock screen at 5:00 | Plays within 3 s; lock screen shows title, show, artwork; pause works | US1.4–1.5, SC-005 |
| 4 | Reopen the episode later (also after force-quitting) | Resumes at about 4:55 | US1.7, SC-004 |
| 5 | Go back to the Library while playing | Mini player above the tab bar; pause from it; tap opens the full player | US1.6 |
| 6 | Seek to the last 10 s and let it end | Episode finished; next play starts at 0; no automatic next episode | US1.8, FR-043 |
| 7 | Start episode A, then B | A stops, keeps its position; B plays | FR-044 |
| 8 | Unplug headphones / take a call | Pauses, position kept | US1.11 |
| 9 | Add the private feed without credentials | Asked for username and password, naming the host; after entering, episodes list and play | US2.2–2.3 |
| 10 | Add `http://` version of a feed | Read over https, or "can't read this feed securely" with Open in browser | R4, US2.4 |
| 11 | Change the server password, pull to refresh | "Sign-in failed", Update sign-in; episodes still listed | US2.5, FR-022 |
| 12 | Export; search the file for the password and username | Not present; the show has `feedAddressMayBePrivate` when its address has a key | US2.7, R14 |
| 13 | Delete the show, Undo; delete again and wait | Undo restores it with sign-in working; after the undo window the Keychain item is gone | R5 |
| 14 | Add an Atom blog and an RSS blog with only summaries | Two "Blog" items; posts open in the reader; the summary-only one shows the "read the full post" banner | US3, R10 |
| 15 | Open a post with pictures in airplane mode | Text shows; pictures show alt text | R10 |
| 16 | Publish a new episode to the fake server; open the show | New episode at the top, marked new; card's count +1 | US4.1 |
| 17 | Wait 4 h (or move the clock), show the Library | Shows on screen are checked once; ones far down aren't until scrolled to | R11 |
| 18 | Remove an untouched and a played episode from the fake feed; refresh | Untouched one gone; played one stays, "No longer in the feed" | US4.3, FR-061 |
| 19 | 301-redirect the feed to another host on the fake server (show has credentials) | Address updated; show asks to sign in again; no request to the new host carries credentials | FR-063 |
| 20 | Share a feed address and an Apple Podcasts show link from Safari | Each saved as a show, confirmed within 1 s; filled in shortly after | US5.1–5.2 |
| 21 | Share a feed while offline | Saved at once; fills in when back online | US5.5 |
| 22 | Open a blog's web page item whose page announces a feed | Card menu offers "Follow as a blog"; it adds the show | US5.3 |
| 23 | VoiceOver, largest text, dark mode, iPad split view on every new screen and the player | Labels read sensibly; nothing clipped; contrast passes the accessibility audit | SC-010 |
| 24 | A 1,500-episode fixture (one old episode played earlier): open, fling to the bottom | No visible jank; 1,000 newest plus the played old one; "Older episodes aren't kept" note at the end | SC-003, R7 |

## Done when

Every scenario passes on iPhone and iPad (iOS phase), then on an Android phone and tablet (Android
phase), the automated checks are green on CI, and the 50-feed set is within SC-002.
