# Feature Specification: Open items from the Library

**Feature Branch**: `004-open-library-item`

**Created**: 2026-12-01

**Status**: Draft

**Input**: User description: "opening an item from the library. Start with opening a web link using an in-app browser that has an option to then open in the device's browser. Then add opening a Youtube video. Then add opening a Facebook post."

## Clarifications

### Session 2026-12-01

- Q: How does an article or Facebook post become finished, since it has no natural end? → A: The
  user marks it finished: "Mark as finished" on the card's menu for every item (and in MeTime's own
  viewers), with "Mark as not finished" to undo; opening alone never finishes it (FR-040, FR-041).
- Q: Should the in-app browser let the user jump to the source's own app? → A: Yes. For items
  from a source with its own app (Instagram, TikTok, X, Threads, Spotify and the like), the in-app
  browser offers "Open in <app>" when that app is installed (FR-012).
- Q: When a Facebook post can't be shown in the post viewer (private, friends-only, removed),
  what does MeTime offer? → A: Opening it in MeTime's in-app browser, where the user can sign in
  to Facebook (preferred, per the constitution's order), or in the Facebook app instead; "Open in
  browser" stays available as in every viewer (FR-006, FR-032).
- Q: May an embedded player be told which app it's in, when the source's terms require it? → A:
  Yes, the app's identification only, never the user's or the install's (FR-051).
- Q: How strictly must the YouTube viewer follow YouTube's rules? → A: Fully; MeTime must not
  break YouTube's embedding rules (FR-026, research R11).
- Q: Does opening an article or Facebook post change it from unplayed to in progress? → A: Only
  after it has been on screen, with the app in the foreground, for at least 10 seconds in one
  opening (FR-042).

## Context

Feature 002 deliberately left available items inert (002 FR-013): tapping a card does nothing, and
the play button over videos is only a visual cue. This feature makes items open. It is delivered
in three slices, in the order the user asked for: web links first, then YouTube videos, then
Facebook posts. Instagram, TikTok, X, Spotify, podcasts, local files will be built as follow on feature.

The constitution sets the preference order for how content plays (Platform & Data Constraints,
Content model): downloaded content in the app, then in the app through the source's embed when the
source supports it, and only last in the source's own app, "the least desirable mode because it
allows the user to be distracted by other content". This spec follows that order whenever MeTime
opens an item itself. Since 2026-12-04 (Constitution v2.4.0) "Open items in their apps" (FR-055) is
on by default, so an item whose source app is installed opens there first; the scenarios below
about MeTime's own viewers apply when that setting is off or the app isn't installed.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Read a saved web link in the app (Priority: P1)

Someone taps an article (or any saved link MeTime has no special viewer for) in the Library. It
opens at once in a browser inside MeTime, over the Library, showing the saved page. They read it,
and close it to land back exactly where they were in the Library. If they want the page in their
device's own browser (to use its reading list, sign-ins or tabs), a clearly labelled "Open in
browser" control in the in-app browser hands the page they're looking at to the device's default
browser.

**Why this priority**: Every saved item has a link, so this makes the whole library usable, and
it's the fallback every later slice relies on.

**Independent Test**: Save an article link, tap its card: the page shows inside MeTime; use "Open
in browser": the same page opens in the device's default browser; close the in-app browser: the
Library shows at the same scroll position.

**Acceptance Scenarios**:

1. **Given** an available article in the Library, **When** the user taps its card, **Then** the
   saved page opens in MeTime's in-app browser within 1 second of the tap (the page itself loads
   at the speed of the network).
2. **Given** the in-app browser is showing a page, **When** the user chooses "Open in browser",
   **Then** the page currently shown (including any link they followed) opens in the device's
   default browser.
3. **Given** the in-app browser is open, **When** the user closes it (close control, back
   gesture or back button), **Then** the Library shows again at the same scroll position, with
   the item's card where it was.
4. **Given** an item was opened, **When** the user later looks at its history (export, or
   Insights when it arrives), **Then** an "opened" event is recorded with the time it was opened,
   and a "time spent" event records how long the in-app browser was showing it, marked as
   estimated.
5. **Given** an item that is unavailable (002 FR-014), **When** the user taps it, **Then** MeTime
   still explains why it's unavailable, as today; it doesn't open.
6. **Given** the device is offline, **When** the user taps an item, **Then** the in-app browser
   opens and shows a plain message that the page needs a connection, with a way to try again;
   nothing is lost or changed in the library except the "opened" event.
7. **Given** a screen reader is on, **When** the user focuses a card, **Then** it offers an
   "Open" action that does the same as a tap, and the in-app browser's controls (close, open in
   browser) are labelled.
8. **Given** the user has read an article, **When** they choose "Mark as finished" on its card's
   menu, **Then** the card shows the finished mark and a "finished" event is recorded; choosing
   "Mark as not finished" on the same menu removes the mark.
9. **Given** the user opened an article and closed it, **When** they return to the Library,
   **Then** the item isn't marked finished; only the user marks it. If it was on screen for at
   least 10 seconds it's now in progress; if they closed it sooner, it's still unplayed.
10. **Given** an Instagram, TikTok or X item opened in the in-app browser and that app is
    installed, **When** the user chooses "Open in Instagram" (or TikTok, X…), **Then** the same
    post or video opens in that app.
11. **Given** the source's app isn't installed, **When** the user looks at the in-app browser's
    options, **Then** no "Open in <app>" option is offered; "Open in browser" still is.

---

### User Story 2 - Watch a saved YouTube video in the app (Priority: P2)

Someone taps a saved YouTube video. It plays inside MeTime in YouTube's own embedded player, not
in the YouTube app, so they watch what they saved without being pulled into recommendations. If
they stop part-way, MeTime remembers where, shows the progress on the card, and the next time they
open it, it continues from there. When the video ends, the item is marked finished. An "Open in
YouTube" control is there for anything the embedded player can't do.

**Why this priority**: Video is MeTime's main content and YouTube is the most common source; the
in-app player is the experience the constitution prefers.

**Independent Test**: Save a YouTube video, tap its card: it plays in MeTime; stop at 1:30 and
close: the card shows progress; open it again: it continues from about 1:30; let it play to the
end: the card shows it finished.

**Acceptance Scenarios**:

1. **Given** a saved YouTube video (including Shorts and links shared from the YouTube app), and
   "Open items in their apps" is off or the YouTube app isn't installed, **When** the user taps its card, **Then** it opens in MeTime's video viewer with YouTube's
   embedded player, and starts playing within 3 seconds on a typical connection.
2. **Given** the user watched part of a video and closes the viewer, **When** they look at the
   Library, **Then** the card shows the progress bar for how far they got, and the item is in
   progress.
3. **Given** a video in progress, **When** the user opens it again, **Then** it continues within
   5 seconds of where they stopped.
4. **Given** a video is playing, **When** it plays to the end, **Then** the item is marked
   finished (the card's finished mark shows) and a "finished" event is recorded.
5. **Given** a finished video, **When** the user opens it again, **Then** it plays from the start
   and the item is in progress again (001 data model: finished → in progress on replay).
6. **Given** the video's owner doesn't allow it to be embedded, it's private, removed, or
   age-restricted, **When** the user opens it, **Then** the viewer says it can't be played here
   and offers "Open in YouTube" and "Open in browser"; nothing in the library changes.
7. **Given** the video viewer is open, **When** the user rotates the device or chooses full
   screen, **Then** the video fills the screen, and returns to the viewer when they leave full
   screen.
8. **Given** a video is playing, **When** the user leaves MeTime or locks the device, **Then**
   playback pauses and the progress so far is kept.
9. **Given** time spent watching, **When** the user closes the viewer, **Then** a "time spent"
   event records how long the video viewer was on screen, marked as estimated (MeTime doesn't
   derive watch time from YouTube's player, per YouTube's developer policies).
10. **Given** the user has never played a YouTube video in MeTime, **When** they open one,
    **Then** before it plays MeTime says once that videos play through YouTube's services, with
    links to YouTube's Terms of Service and Google's Privacy Policy, and plays it when they
    continue.
11. **Given** a YouTube video is playing, **When** the user taps a link in the player (the
    YouTube logo, the title, a suggested video), **Then** it opens in the YouTube app when
    installed, otherwise in the device's browser.

---

### User Story 3 - See a saved Facebook post in the app (Priority: P3)

Someone taps a saved Facebook post, video or reel. It shows inside MeTime as Facebook's embedded
post (text, pictures, and video that plays in place), without opening the Facebook app or its
feed. If Facebook doesn't let the post be shown that way (it's private, removed, or only for
signed-in friends), MeTime lets the user log in to Facebook within the in-app browser or open it in the Facebook app instead.

**Why this priority**: Facebook is a common source of saved items, and its app is exactly the kind
of distraction MeTime aims to avoid, but its posts are harder to show than YouTube videos. (With
"Open items in their apps" on, the default since 2026-12-04, a post opens in the Facebook app when
it's installed; this story covers opening it in MeTime.)

**Independent Test**: Save a public Facebook post and a public Facebook video, tap each card: each
shows inside MeTime; save a post that isn't public, tap it: MeTime explains and offers to open it
in the in-app browser (where the user can sign in to Facebook and see it) or in the Facebook app.

**Acceptance Scenarios**:

1. **Given** a saved public Facebook post, **When** the user taps its card, **Then** the post
   shows in MeTime's post viewer within 3 seconds on a typical connection.
2. **Given** a saved public Facebook video or reel, **When** the user opens it, **Then** the video
   plays in place in the viewer.
3. **Given** a post Facebook won't show this way, **When** the user opens it, **Then** the viewer
   says it can't be shown here and offers, first, to open it in MeTime's in-app browser, where
   they can sign in to Facebook to see it, then "Open in Facebook" (when the Facebook app is
   installed) and "Open in browser".
4. **Given** the user signed in to Facebook in the in-app browser, **When** they later open
   another post Facebook won't embed and choose the in-app browser, **Then** they're still signed
   in wherever the platform's in-app browser keeps its sign-ins; MeTime never sees or stores them.
5. **Given** the user follows a link inside the post, **When** they tap it, **Then** it opens in
   the in-app browser (User Story 1), never by replacing the post viewer with Facebook's site.
6. **Given** a Facebook item was opened, **When** the user closes the viewer, **Then** an "opened"
   event and an estimated "time spent" event are recorded, as for web links.
7. **Given** the post viewer is open, **When** the user chooses "Mark as finished", **Then** the
   item is finished and its card shows the finished mark when they return to the Library.

---

### Edge Cases

- **Links MeTime must not open**: an item whose saved address isn't a web address (`http`/`https`)
  is never opened, by any viewer; the user sees a message that it can't be opened. (Saved links
  are already restricted to web addresses by feature 003; this guards older or imported data.)
- **Short links**: a YouTube or Facebook short link that hasn't been resolved yet opens in the
  in-app browser, which follows it; it never fails because it wasn't resolved first.
- **YouTube playlists, channels, live streams and YouTube Music links**: a playlist or channel
  link opens in the in-app browser. A live stream plays in the video viewer without resuming (no
  fixed position). YouTube Music links open in the in-app browser.
- **Item deleted while open**: if the item is deleted (for example from another window on iPad)
  while its viewer is open, the viewer stays open; closing it records nothing more for that item.
- **Opening twice quickly**: a double tap opens one viewer, not two, and records one "opened"
  event.
- **Very long viewing**: time spent is capped at the time the viewer was actually on screen with
  the app in the foreground; time with the app in the background or the screen locked doesn't
  count.
- **Progress without a known length**: if the video's length isn't known yet, the progress bar
  appears once the player reports it; until then the item is in progress without a bar.
- **Saved item's details out of date**: if the player reports a different length from the one
  saved, the saved length is updated so progress shows correctly.
- **Sign-ins**: the in-app browser may share the device browser's sign-ins where the platform
  provides that; MeTime never sees or stores them.
- **Reduce motion**: opening and closing viewers use the platform's standard transitions, which
  follow the system's reduce-motion setting.
- **Large text and tablets**: viewer controls follow the system text size; on tablets, viewers
  can fill the screen or sit beside the Library, following each platform's conventions.

## Requirements *(mandatory)*

### Functional Requirements

**Opening (all slices)**

- **FR-001**: Tapping an available item's card MUST open it (replacing 002 FR-013). Screen
  readers MUST offer an "Open" action on the card that does the same. Unavailable items keep
  explaining why (002 FR-014).
- **FR-002**: MeTime MUST choose how to open an item by its source, in the constitution's order:
  the source's in-app viewer where this feature provides one (YouTube: User Story 2; Facebook:
  User Story 3), otherwise the in-app browser (User Story 1). It MUST NOT open the source's own app
  unless the user chooses "Open in <source>" (FR-012, FR-025, FR-032) or "Open items in their
  apps" is on (FR-055, on by default since 2026-12-04).
- **FR-003**: Only web addresses (`http` and `https`) MUST ever be opened, by any viewer or
  hand-off; anything else is refused with a message.
- **FR-004**: Opening MUST record an "opened" event for the item, once per opening, at the time it
  opened. Closing a viewer MUST record a "time spent" event for the time the viewer was on screen
  with the app in the foreground, marked as estimated, for every viewer (MeTime never derives
  watch time from a source's player data). Nothing is recorded for openings shorter
  than 2 seconds of time spent beyond the "opened" event.
- **FR-005**: Opening an item MUST NOT change its place in the Library (the Library stays ordered
  by when items were saved), and closing a viewer MUST return to the Library at the same scroll
  position.
- **FR-006**: Every viewer MUST offer "Open in browser", which hands the address currently shown
  (or, for the video and post viewers, the item's address) to the device's default browser.
- **FR-007**: When a viewer can't show an item (offline, blocked from embedding, private, removed,
  age-restricted, or a load error), it MUST say so in plain words and offer the fitting
  alternatives (try again, "Open in browser", "Open in <source>" when that app is installed). It
  MUST never leave a blank screen and MUST never change or remove the item.

**In-app browser (User Story 1)**

- **FR-010**: The in-app browser MUST show the item's saved address, let the user follow links
  within it, show which site they're on, and offer close, reload and "Open in browser".
- **FR-011**: The in-app browser MUST use the platform's own in-app browsing experience, so it
  looks and behaves as users expect on each platform, including its own privacy protections and
  reader features where the platform provides them.
- **FR-012**: For an item whose source has its own app (at least Instagram, TikTok, X, Threads,
  Spotify, YouTube and Facebook), the in-app browser MUST offer "Open in <app>", named after that
  app, when the app is installed on the device; it opens the item's own address in that app.
  When the app isn't installed, the option MUST NOT be offered. Where the platform's in-app
  browser can't show MeTime's own buttons, the option MUST be in its menu or share options.

**YouTube video viewer (User Story 2)**

- **FR-020**: YouTube videos (watch, short, Shorts, mobile and embed links, and links resolved to
  a YouTube video by feature 003) MUST play in MeTime's video viewer through YouTube's own embedded
  player, using YouTube's privacy-enhanced embedding.
- **FR-021**: The viewer MUST start at the saved progress when the item is in progress, and from
  the start when it's unplayed or finished.
- **FR-022**: While playing, MeTime MUST keep the item's progress up to date, at least every 10
  seconds and when the viewer closes or the app leaves the foreground, so a crash or force-quit
  loses at most 10 seconds.
- **FR-023**: Playing to the end MUST mark the item finished and record a "finished" event;
  replaying a finished item MUST put it back in progress (001 data model state transitions).
- **FR-024**: The viewer MUST offer full screen, follow device rotation in full screen, and pause
  playback when the app leaves the foreground. It MUST NOT play in the background (YouTube's
  developer policies) or in picture-in-picture (which would keep playing outside MeTime).
- **FR-025**: The viewer MUST offer "Open in YouTube" (the YouTube app when installed, otherwise
  the YouTube site in the device's browser), starting at the current position where possible.

- **FR-026**: The video viewer MUST follow YouTube's embedding rules (research R4, R11): MeTime
  identifies itself to the player; nothing of MeTime's sits over the player; ads, links, cookies
  and the player's controls are left as YouTube provides them; links tapped in the player open in
  the YouTube app when installed, otherwise the device's browser; playback starts only once the
  player is on screen. Before the first YouTube video plays, MeTime MUST say once that videos play
  through YouTube's services and link YouTube's Terms of Service and Google's Privacy Policy; the
  same links MUST always be in Settings and in MeTime's privacy policy.

**Facebook post viewer (User Story 3)**

- **FR-030**: Facebook posts, videos and reels (including short and share links resolved by
  feature 003) MUST show in MeTime's post viewer through Facebook's own public embed for posts and
  videos, with no sign-in and no app key.
- **FR-031**: Links followed inside an embedded post MUST open in the in-app browser (FR-010), not
  inside the post viewer.
- **FR-032**: The viewer MUST offer "Open in Facebook" (the Facebook app when installed, otherwise
  the site in the device's browser) and "Open in browser". When Facebook won't show a post through
  its embed, the viewer MUST first offer to open it in MeTime's in-app browser (FR-010), where the
  user can sign in to Facebook to see it. MeTime can tell only that the post didn't load at all
  (Facebook's own "not available" message is inside its frame), so the offer appears with that
  message, not all the time (tester's decision, 2026-12-02). Signing in to Facebook MUST happen only in the
  platform's in-app browser, never in MeTime's post viewer; MeTime never sees or stores the
  sign-in.
- **FR-033**: A Facebook item's finished state follows FR-040.

**Finished state for items that aren't played**

- **FR-040**: For web links and Facebook posts, which have no natural end, the user marks the
  item finished themselves. "Mark as finished" MUST be on the card's menu (with Delete, 003
  FR-028, and as a screen-reader action) for every item, and in the post viewer. Marking an item
  finished MUST set it finished, show the card's finished mark and record a "finished" event. A
  finished item's menu MUST offer "Mark as not finished" instead, which puts it back to in
  progress when it has progress or a "time spent" event of at least 10 seconds, otherwise to
  unplayed, and records nothing further; its earlier "finished" event stays (history is edited in
  Insights, Constitution VI). Opening a page or post MUST NOT mark it finished by itself.
- **FR-041**: Videos MUST also offer "Mark as finished" on the card's menu and in the video
  viewer, for videos the user considers done without watching to the end.
- **FR-042**: An unplayed web link or Facebook post MUST become in progress once a single opening
  has kept it on screen, with the app in the foreground, for at least 10 seconds (the same time
  FR-004 counts). Shorter openings MUST leave it unplayed. Opening never changes a finished item's
  state. Videos become in progress once they have progress (FR-021, FR-022).

**Privacy and security**

- **FR-050**: Opening an item MUST be the only thing that loads its page, player or post: MeTime
  MUST NOT preload, prefetch or keep content loading after a viewer closes.
- **FR-051**: Viewers MUST send only what showing the item needs, and add nothing that identifies
  the user or the install: no MeTime identifiers, no referrer naming MeTime beyond what the
  platform's in-app browser sends by itself, except the app identification a source's embedding
  terms require (for YouTube, the app's own ID as the referrer), and nothing from the user's notes
  or library. The source's own cookies are left as the source sets them in its player (YouTube,
  FR-026); sign-ins in the platform's in-app browser are the user's, as in any browser
  (Constitution III v2.3.0, "Content the user opens").
- **FR-052**: Content shown in viewers is untrusted (Constitution X). It MUST NOT be able to run
  script in MeTime's own context or reach the user's library, and the only messages MeTime accepts
  from an embedded player are its playback events (ready, playing, paused, position, ended,
  error), which are checked before use.
- **FR-053**: Logs and diagnostics MUST NOT include item titles, addresses, or what was opened
  (Constitution X); counts and error kinds only.
- **FR-054**: The privacy policy and store privacy declarations MUST say that opening an item loads
  it from its source (and, for YouTube and Facebook, through their embedded players), and the
  no-network tests MUST confirm that nothing is loaded until the user opens an item.
- **FR-055**: Settings MUST offer "Open items in their apps", on by default (owner's decision,
  2026-12-04; it was off by default before). When on, tapping an
  item opens it in its source app (YouTube, Facebook, Spotify and the others with an app) when that
  app is installed, at the player's place where the app takes one, instead of in MeTime; items with
  no source app, or whose app isn't installed, open in MeTime as usual. MeTime records the opening
  but no time spent or progress for an item opened in another app (tester's request, 2026-12-03).

**Parity, accessibility, language**

- **FR-060**: All three slices MUST work the same on iOS/iPadOS and Android phones and tablets
  (Constitution IV), each using its platform's conventions for in-app browsing, sheets or full
  screen, and back navigation.
- **FR-061**: Every viewer control MUST have a screen-reader label, follow the system text size,
  meet WCAG 2.1 AA contrast in light and dark, and follow reduce motion.
- **FR-062**: All new text MUST be in the device's language through the app's existing string
  resources.

### Key Entities

- **Content item** (existing): gains nothing new in storage. Opening uses its address and source;
  the video viewer reads and updates its state (unplayed, in progress, finished), progress and
  length.
- **Engagement event** (existing): this feature starts recording "opened", "time spent" (time on
  screen, estimated) and "finished" events, which feature 003 and
  the export already carry.
- **Viewer** (new, not stored): how an item is shown — in-app browser, video viewer or post
  viewer — chosen from the item's source (FR-002).

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: From a tap on any available card, its viewer is on screen within 1 second on a
  mid-range device, for 95% of openings.
- **SC-002**: When it opens in MeTime (FR-055 off, or the app not installed), a saved YouTube video starts playing within 3 seconds of the tap on a typical
  connection for 90% of openings; a public Facebook post shows within 3 seconds for 90% of
  openings.
- **SC-003**: Every saved item with a web address can be opened in some way: 100% of openings end
  in the content, or in a message with at least one working alternative — never a blank screen or
  a crash.
- **SC-004**: In MeTime's video viewer, re-opening a YouTube video in progress continues within 5 seconds of where it was
  stopped, in 95% of cases, including after the app was closed.
- **SC-005**: In usability checks, 9 out of 10 people find "Open in browser" without help within
  10 seconds.
- **SC-006**: No content is loaded for any item until it's opened, and nothing loaded carries a
  MeTime identifier, as confirmed by the no-network tests.
- **SC-007**: Each opening produces exactly one "opened" event, and its time-spent event is within
  5 seconds of the time the viewer was on screen with the app in the foreground.
- **SC-008**: All viewers pass the platform accessibility checks (screen reader, largest text
  sizes, contrast in light and dark) on phones and tablets on both platforms.

## Assumptions

- **In-app browser**: the platform's own in-app browser (the one other apps use to show a web page
  without leaving the app) is used rather than a browser MeTime builds itself. It already has a
  clear way to open the page in the device's browser, matches each platform's look, may share the
  device browser's sign-ins (useful for paywalled articles), and keeps the page's script away from
  MeTime. Its limit is that MeTime can't add its own controls inside it on every platform, which
  is why "Mark as finished" for articles lives on the card's menu (FR-040).
- **Embedded players are the source's own**: YouTube's embedded player and Facebook's embedded
  posts are the "embed links" the constitution prefers. They load from YouTube and Facebook, show
  whatever those services show (including ads), and follow their terms: for YouTube, no background
  play, nothing over the player, and the app identifies itself to the player (FR-051).
  Constitution v2.3.0 ("Content the user opens") allows sending what the hosting service requires
  to play the content, such as YouTube's app identification and its own cookies in its player, and
  nothing that identifies the user.
- **Online only**: this feature opens content from the network. Downloading content to watch or
  read offline is a later feature; offline, viewers explain and offer to try again (scenario 1.6).
- **Other sources**: Instagram, TikTok, X, Threads, Spotify, podcasts, RSS and local files open in
  the in-app browser in this feature, with "Open in <app>" for those with their own app (FR-012),
  or, for local files, aren't openable until local folders arrive. Their own in-app viewers are
  later slices.
- **No new stored data**: everything needed (state, progress, length, engagement events) already
  exists from features 001–003, so no schema change is expected.
- **Time spent** is the time a viewer was on screen with the app in the foreground, marked as
  estimated for every viewer. For YouTube, MeTime doesn't turn the player's data into watch-time
  figures, which YouTube's developer policies don't allow.
  Insights, which will show these figures, is a later feature.
- **Order of delivery**: the three user stories are independent and can ship one at a time, in
  priority order, as the user asked.
