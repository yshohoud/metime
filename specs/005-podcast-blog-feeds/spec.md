# Feature Specification: Podcasts and blogs from their feeds

**Feature Branch**: `005-podcast-blog-feeds`

**Created**: 2026-12-04

**Status**: Draft

**Input**: User description: "Support entire podcasts and blogs (not a single episode) via Atom/RSS feeds with optional username and password credentials. Each podcast shows as one item in the library with visual indication that it is a collection of shows. Tapping on one opens a screen with list of episodes and user can play any one of them. Focus initially on iOS until we get it right then move to Android."

## Clarifications

### Session 2026-12-04

- Q: How should a blog post be shown? → A: In MeTime's own reader from the feed's text (full post
  or summary), with "Open in browser" for the web page (User Story 3, FR-050).
- Q: When else should MeTime check feeds for new episodes? → A: Also when the Library is shown,
  at most once every few hours per show; no background refresh in this feature (User Story 4,
  FR-060).

## Context

Until now every Library item is one thing: a video, an episode, an article or a link. Feature 003
recognises RSS feeds as a source but saves a feed's address like any other link, and feature 004
opens it in the in-app browser, which shows raw feed text. This feature adds the first item that
holds other things: a **show** (a podcast or a blog), saved once from its feed, appearing in the
Library as one item that is visibly a collection, and opening to the list of its episodes or posts.

It also brings MeTime's first own audio player. The constitution's order for playback (Platform &
Data Constraints, Content model) prefers playing in the app; a feed's episodes are plain audio or
video files, so they play in MeTime itself rather than in another app.

**Delivery order**: iOS first, as the user asked, until it's right; then Android. Constitution IV
(parity) still applies: the feature is "done" only when it works on both platforms. The rules
(reading feeds, matching episodes, what's new, what's finished) are specified once and verified by
shared tests, so Android follows the same behaviour. See User Story 6 and Assumptions.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Add a podcast and play an episode (Priority: P1)

Someone has a podcast's feed address (copied from the podcast's website or shared from another
app). They add it to MeTime. The Library shows one new item for the whole podcast, with its
artwork and title, styled so it's clearly a collection of episodes rather than a single one (for
example stacked artwork and an episode count). Tapping it opens the show's screen: its artwork,
title, description and the list of episodes, newest first. They tap any episode and it starts
playing in MeTime. They can pause, skip forward and back, scrub, and keep listening with the
screen locked or while using another app, controlling it from the lock screen. Coming back later,
the episode continues where they stopped.

**Why this priority**: This is the core of the request: a whole podcast as one Library item, a
screen of episodes, and playing any of them. Everything else builds on it.

**Independent Test**: Add a public podcast feed; the Library shows one collection item with the
podcast's artwork and an episode count; open it: the episodes are listed newest first; play the
third one, lock the phone, pause from the lock screen at 5:00, reopen the episode later: it
resumes at 5:00.

**Acceptance Scenarios**:

1. **Given** the user is in the Library, **When** they choose "Add item" and enter a
   feed address, **Then** MeTime checks the feed and, within 5 seconds on a typical connection,
   adds one item for the show to the top of the Library with its title and artwork.
2. **Given** a show item in the Library, **When** the user looks at it, **Then** it is visibly a
   collection (distinct from a single episode or article) and shows how many episodes it has and
   how many are new; screen readers announce it as a podcast or blog with that count.
3. **Given** a show item, **When** the user taps it, **Then** the show's screen opens with its
   artwork, title, author, description and every episode in the feed, newest first, each with its
   title, date, length and whether it's unplayed, in progress (with progress) or finished.
4. **Given** the show's screen, **When** the user taps an episode, **Then** it starts playing in
   MeTime within 3 seconds on a typical connection, with play/pause, skip back 15 seconds, skip
   forward 30 seconds, a scrubber, elapsed and remaining time, and playback speed.
5. **Given** an episode is playing, **When** the user locks the screen or switches to another app,
   **Then** playback continues and the system's lock-screen and control-centre controls show the
   episode's title, show and artwork and control it.
6. **Given** an episode is playing, **When** the user leaves the player (back to the show's screen
   or the Library), **Then** a compact "now playing" bar stays at the bottom of MeTime's screens,
   from which they can pause or reopen the player.
7. **Given** the user stopped an episode part way, **When** they play it again, **Then** it
   resumes from where they stopped (a few seconds earlier, so they pick up the thread).
8. **Given** an episode plays to its end, **When** it finishes, **Then** it is marked finished and
   playback stops (no automatic next episode in this feature).
9. **Given** an episode, **When** the user chooses "Mark as finished" or "Mark as not finished" on
   it, **Then** its state changes as for any item (feature 004 FR-040, FR-041).
10. **Given** the feed's episode is a video, **When** the user taps it, **Then** it plays in
    MeTime's video player with the same controls and resume behaviour.
11. **Given** playback is interrupted (a call, another app's audio, headphones unplugged),
    **When** the interruption happens, **Then** playback pauses following the platform's
    conventions and the position is kept.

---

### User Story 2 - Add a private feed with a username and password (Priority: P2)

Someone supports a creator and gets a private, members-only feed that needs a username and
password, or runs a private blog. When they add the feed, MeTime asks for the username and
password (or they enter them up front), keeps them safely on the device, and uses them every time
it checks that feed or plays its episodes. If the password changes, MeTime says so and lets them
update it.

**Why this priority**: The user asked for optional credentials explicitly; private feeds are a
common way people get premium podcasts. It builds on User Story 1.

**Independent Test**: Add a feed served behind a username and password: MeTime asks for them,
then lists the episodes and plays one. Change the password on the server: the next check says
the sign-in failed and offers to update it; after updating, it works again. Export the library:
no password appears in it.

**Acceptance Scenarios**:

1. **Given** the add screen, **When** the user opens "This feed needs a sign-in", **Then** they can
   enter a username and password along with the address.
2. **Given** the user added a feed without credentials, **When** the feed's server asks for a
   sign-in, **Then** MeTime asks for a username and password for that server (naming the server's
   address) instead of failing.
3. **Given** valid credentials, **When** the feed is checked or an episode plays, **Then** MeTime
   sends them only to the feed's own server and only over an encrypted connection.
4. **Given** the feed's address isn't encrypted (`http`), **When** the user enters credentials,
   **Then** MeTime refuses to send them and explains why, offering to try the encrypted address.
5. **Given** stored credentials stop working, **When** MeTime next checks the feed, **Then** the
   show's screen and card say the sign-in failed and offer "Update sign-in"; the episodes already
   known stay listed and playable where their files don't need the sign-in.
6. **Given** a show with credentials, **When** the user views the show's settings, **Then** they
   can change or remove the credentials; the password is never shown in full.
7. **Given** a show with credentials, **When** the user exports their library, erases all data or
   deletes the show, **Then** the credentials are never in the export, and are removed from the
   device with the show or the erase.

---

### User Story 3 - Follow a blog and read its posts (Priority: P3)

Someone adds a blog's feed (RSS or Atom). The Library shows the blog as one collection item, like
a podcast but marked as a blog. Opening it lists its posts, newest first; tapping a post shows it
to read. They mark posts finished as they go.

**Why this priority**: The user asked for blogs alongside podcasts. It reuses User Stories 1–2
for adding, the collection item and the list; only reading a post differs.

**Independent Test**: Add an Atom blog feed and an RSS blog feed; each shows as one blog item;
open one, tap a post: it shows for reading; mark it finished: the list shows it finished and the
blog's new count drops by one.

**Acceptance Scenarios**:

1. **Given** a blog feed (RSS or Atom), **When** it's added, **Then** the Library shows one item
   for the blog, marked as a blog (not a podcast), with its title, picture (or the blog
   placeholder) and number of posts.
2. **Given** the blog's screen, **When** the user taps a post, **Then** the post is shown for
   reading in MeTime's own reader, using the post's text as the feed provides it (so it works
   offline and for private feeds whose web pages also need a sign-in), with "Open in browser" for
   the post's web page.
3. **Given** the feed gives only a summary of the post, **When** the post is shown, **Then** the
   reader shows the summary and makes clear the full post is on the web, with "Open in browser"
   prominent.
4. **Given** a post was shown, **When** the user returns to the list, **Then** it's in progress
   (after 10 seconds on screen, as feature 004 FR-042) and can be marked finished.
5. **Given** a post's text contains pictures, links, embedded media or script, **When** it's
   shown, **Then** links open in the in-app browser, nothing in the post can run script in
   MeTime, and nothing loads until the post is opened.

---

### User Story 4 - Keep shows up to date (Priority: P4)

New episodes and posts appear without the user doing anything special. When the user opens the
show's screen or pulls to refresh, MeTime checks the feed; new episodes appear at the top marked
new, and the Library card's "new" count reflects them.

**Why this priority**: A show that never updates is only half useful, but the first three stories
can be tested with a fixed feed.

**Independent Test**: Add a test feed, then publish a new episode to it; open the show's screen:
the new episode is at the top, marked new, and the Library card counts one new episode.

**Acceptance Scenarios**:

1. **Given** a show, **When** the user opens its screen or pulls to refresh, **Then** MeTime checks
   the feed and shows new episodes at the top, marked new, within 5 seconds on a typical
   connection; the list already known shows at once while the check runs.
2. **Given** a show last checked more than 4 hours ago, **When** the Library is shown with that
   show on or near the screen, **Then** MeTime checks that show's feed and its card's "new" count updates when the check finishes,
   without moving the card or disturbing scrolling; shows checked within the last 4 hours aren't
   checked again, and MeTime never checks feeds while it isn't open.
3. **Given** an episode was removed from the feed by its publisher, **When** MeTime checks the
   feed, **Then** an episode the user has started or finished stays listed (marked as no longer in
   the feed, still playable while its file is reachable); one they never touched is removed.
4. **Given** the publisher changes an episode's title, description or file, **When** MeTime
   checks the feed, **Then** the episode is updated in place, keeping its progress and history.
5. **Given** a check fails (offline, server error, feed broken), **When** the user looks at the
   show, **Then** the episodes already known are still listed, the screen says the update failed
   and when the show was last updated, and nothing already known is removed.
6. **Given** the feed has moved (a permanent redirect or the feed's own "new address" notice),
   **When** MeTime checks it, **Then** it follows and keeps the new address from then on, keeping
   episodes, progress and credentials only if the new address is on the same server.

---

### User Story 5 - Add a show from the share sheet (Priority: P5)

Someone is on a podcast's or blog's website, or in a podcast app, and shares the show (not an
episode) to MeTime. MeTime saves it as a show, just as if it had been added in the app.

**Why this priority**: Capture through the share sheet is MeTime's main way in (Constitution II),
but adding by address in the app (User Story 1) already makes the feature usable.

**Independent Test**: Share a feed address from the browser, and an Apple Podcasts show link, to
MeTime: each is saved as one show item with its episodes.

**Acceptance Scenarios**:

1. **Given** the user shares a feed address to MeTime, **When** it's saved, **Then** it's saved as
   a show (podcast or blog) and confirmed as in feature 003, not as a plain link.
2. **Given** the user shares a podcast's page from a podcast directory that publishes the feed
   address (at least Apple Podcasts show links), **When** it's saved, **Then** MeTime finds the
   podcast's feed from the directory's public details and saves the show.
3. **Given** the user shares a website's address whose page announces its feed, **When** it's
   saved, **Then** it's saved as a web link as today; the item offers "Follow as a blog" (or
   podcast), which adds the show from the announced feed.
4. **Given** a shared feed needs a sign-in, **When** it's saved from the share sheet, **Then** the
   show is saved at once (capture never waits on the network, Constitution II) and asks for the
   sign-in the first time it's opened in MeTime.
5. **Given** the device is offline when a feed is shared, **When** it's saved, **Then** the show is
   saved with its address and fills in its details and episodes once the feed can be read.

---

### User Story 6 - The same on Android (Priority: P6)

Once the iOS version is right, Android gets the same feature: adding shows (in the app and from
the share sheet), credentials, the collection item, the show's screen, playing in MeTime with
background playback and system controls, reading posts and keeping shows up to date, following
Android's conventions.

**Why this priority**: The user asked for iOS first; parity (Constitution IV) completes the feature.

**Independent Test**: Run User Stories 1–5's independent tests on an Android phone and tablet:
the same feeds give the same shows, episodes, states and results as on iOS.

**Acceptance Scenarios**:

1. **Given** the same feed on iOS and Android, **When** it's added on each, **Then** both list the
   same episodes in the same order with the same new, in-progress and finished rules.
2. **Given** an episode playing on Android, **When** the user leaves the app, **Then** playback
   continues with the system's media notification and lock-screen controls, following Android's
   conventions.

---

### Edge Cases

- **Not a feed**: an address that isn't a readable RSS or Atom feed (a web page, a broken or
  empty file) is refused at "Add" with a plain message; when the page announces a feed, MeTime
  offers that feed instead. From the share sheet it's saved as a link (never rejected,
  Constitution II).
- **Same show twice**: adding a show that's already in the Library (same feed address, or one that
  redirects to it) opens the existing show instead of adding a second one, and says so.
- **A single episode already saved**: a separately saved episode of the same podcast stays a
  separate Library item; this feature doesn't merge them.
- **Huge feeds**: a show keeps at most 1,000 episodes: the newest 1,000 by date, plus any older
  episode the user has started, finished or otherwise used (those are never dropped). Older
  untouched episodes beyond the limit aren't listed; the show's screen says so at the end of the
  list, with "Open in browser" for the show's web page. Large feeds stay responsive while scrolling
  and add within the same time target.
- **Feeds without dates, artwork or lengths**: episodes without dates keep the feed's order;
  missing artwork uses the show's, then the kind's placeholder; a missing length appears once
  playback reports it.
- **Episode with no playable file**: a podcast episode whose file is missing or of a type MeTime
  can't play opens its web page (if any) in the in-app browser, or says it can't be played.
- **File on another server**: episode files often live on a different server (a media host) than
  the feed. Credentials go only to the feed's own server; if the file's server asks for a sign-in,
  the episode says it can't be played without it.
- **Feed address with a private key in it**: some private feeds put a secret in the address
  instead of a password. The address is kept like any saved address, but MeTime never shows it in
  logs or diagnostics, and the export marks it as private (see Assumptions).
- **Untrusted feed content**: titles, descriptions, show notes and post text are untrusted
  (Constitution X): formatting is kept, script and active content are removed, and no picture or
  embedded content loads until its episode or post is opened (artwork excepted, as for cards).
- **Very large files**: playback streams; nothing is downloaded in full ahead of time in this
  feature.
- **Deleting a show**: removes it and its episodes from the Library with undo, as feature 003
  deletes items (marked deleted, history kept for Insights); playback of its episode stops; its
  credentials are removed from the device when the deletion can no longer be undone.
- **Playing while the show is updated**: an episode keeps playing even if a check removes or
  changes it.
- **Two episodes**: starting another episode stops the first and keeps its position.
- **Offline**: the show's screen and episode list work offline with what's known; playing an
  episode needs a connection in this feature and says so.
- **Large text, screen readers, tablets**: the show's screen, episode rows and player follow the
  system text size and screen reader; on tablets the show's screen and player follow each
  platform's layout conventions.

## Requirements *(mandatory)*

### Functional Requirements

**Shows in the Library**

- **FR-001**: MeTime MUST support a new kind of item, a **show**, of two types, **podcast** and
  **blog**, holding its own list of **episodes** (posts, for a blog).
- **FR-002**: A show MUST appear in the Library as one item, never as one item per episode, and
  MUST look clearly different from a single item: a collection treatment, its type (podcast or
  blog), its number of episodes and its number of new episodes. Screen readers MUST announce the
  same.
- **FR-003**: A show's place in the Library MUST follow the same order as every item (when it was
  saved); new episodes don't move it.
- **FR-004**: Tapping a show (or the screen reader's "Open" action) MUST open the show's screen.
  Shows MUST take part in what Library items do today (delete with undo, export, erase). "Mark as
  finished" applies to episodes, not to a whole show.

**Adding a show**

- **FR-010**: The Library MUST offer "Add item", where the user enters or pastes any link (a post,
  video, article, feed or website) and, optionally, a feed's username and password. (Changed
  2026-12-18; it was "Add podcast or blog", for feeds only.)
- **FR-011**: MeTime MUST read RSS 2.0 (including the common podcast extensions for episode files,
  artwork and lengths) and Atom 1.0 feeds, and decide whether a feed is a podcast (its entries have
  audio or video files) or a blog.
- **FR-012**: When the address is a site's home page or a top-level page that announces a feed,
  MeTime MUST follow that feed, or offer the feeds when there are several, with saving the link
  instead. Any other link (a post or video from a known app, an article, a page inside a site, one
  with no feed, or one that can't be read or reached) MUST be saved to the Library as sharing it
  would save it (feature 003). An address that names a show (a
  feed's address, or an Apple Podcasts show link) but has no feed MUST say so plainly.
- **FR-013**: Sharing a feed address, or a show link from a podcast directory that publishes the
  feed address (at least Apple Podcasts), to MeTime MUST save a show (FR-008 of feature 003 gains
  shows), with the same capture guarantees as feature 003: saved locally first, confirmed within
  a second, details filled in afterwards.
- **FR-014**: Adding a show that's already in the Library (same feed address after redirects)
  MUST NOT create a second one.

**Credentials**

- **FR-020**: A show MAY have a username and password. MeTime MUST ask for them when the feed's
  server asks for a sign-in, and let the user change or remove them in the show's settings.
- **FR-021**: Credentials MUST be stored only in the platform's secure store, MUST be sent only to
  the feed's own server (the same host as the feed address, including after redirects on that
  host) and only over an encrypted connection, and MUST never appear in the export, logs,
  diagnostics, crash reports or on screen in full.
- **FR-022**: When stored credentials are rejected, MeTime MUST say the sign-in failed on the show
  and its card and offer "Update sign-in", keeping everything already known.
- **FR-023**: Deleting a show (once undo is no longer possible) and erasing all data MUST remove
  its credentials from the device.

**The show's screen**

- **FR-030**: The show's screen MUST show the show's artwork, title, author, description and its
  episodes newest first (feed order when there are no dates), each with title, date, length, a
  "new" mark, and its state (unplayed, in progress with progress, finished).
- **FR-031**: The show's screen MUST show the episodes already known at once, without waiting for
  the network, and say when the show was last updated and whether the last check failed.
- **FR-032**: Each episode MUST offer play (or read, for posts), mark as finished / not finished,
  show notes (its description), and "Open in browser" for its web page when it has one.
- **FR-033**: An episode is **new** from when MeTime first sees it in the feed until the user plays
  or opens it, marks it finished, or chooses "Mark all as seen" on the show. The episodes present
  when a show is first added MUST NOT all count as new: only the latest one does.

**Playing episodes**

- **FR-040**: Podcast episodes MUST play in MeTime (audio in MeTime's audio player, video in its
  video player), streaming from the episode's file address, with play/pause, skip back 15
  seconds, skip forward 30 seconds, scrubbing, elapsed and remaining time, and playback speed
  (0.8× to 2×).
- **FR-041**: Audio MUST keep playing when the screen is locked or the user is in another app, and
  be controllable from the system's lock screen, control centre (iOS) or media notification
  (Android), headphones and connected cars' standard media controls, showing the episode's title,
  show and artwork.
- **FR-042**: A compact now-playing bar MUST stay visible on MeTime's screens while an episode is
  playing or paused, until the user stops it.
- **FR-043**: Playback MUST remember each episode's position and resume from a few seconds before
  it; an episode that plays to its end (or within its last few seconds) MUST become finished and
  play from the start next time. Interruptions MUST pause and keep the position.
- **FR-044**: Only one episode plays at a time; starting another keeps the first one's position.
- **FR-045**: Playing an episode MUST record the same engagement events as feature 004 (opened,
  time spent, finished) against that episode, so Insights can later count them by show. Time spent
  listening MAY be measured from MeTime's own player (it's MeTime's player, not a source's) and is
  then recorded as measured, not estimated.

**Reading posts**

- **FR-050**: Tapping a blog post (or a podcast episode without a playable file but with a web
  page) MUST show it in MeTime's own reader, from the text the feed provides (the full post, or
  its summary when that's all the feed gives, clearly marked), with "Open in browser" for its web
  page. Shown posts MUST work offline once their show has been checked (remote pictures in them
  need a connection).
- **FR-051**: Feed content shown in MeTime MUST be treated as untrusted (Constitution X): no
  script or active content runs in MeTime; links open in the in-app browser; remote pictures and
  embedded media in a post load only when the post is opened.

**Keeping up to date**

- **FR-060**: MeTime MUST check a show's feed when the user opens the show's screen and when they
  pull to refresh, and when the show is added. When the Library is shown, it MUST also check each
  show on or near the screen that was last checked more than 4 hours ago (Constitution III: only
  when the feature needs it), at most once per show in that time, without blocking
  or reordering the Library. MeTime MUST NOT check feeds in the background in this feature.
- **FR-061**: A check MUST add new episodes, update changed ones in place (keeping progress and
  history), and remove episodes no longer in the feed only if the user never started, finished or
  otherwise used them; used ones stay, marked as no longer in the feed.
- **FR-062**: A failed check MUST keep everything already known and say so on the show's screen
  (Constitution XI); it MUST time out rather than hang and be retried at the next check.
- **FR-063**: MeTime MUST follow a feed that has permanently moved and keep the new address; it
  MUST NOT carry credentials to a different server.
- **FR-064**: Checks MUST ask the server only for changes where the server supports it, to save
  data and battery.

**Privacy, network and errors**

- **FR-070**: Requests for a show (its feed, artwork, episode files and post pictures) MUST go only
  to the addresses the feed names, MUST carry no MeTime identifier, install ID or account ID, and
  only the credentials FR-021 allows; they MUST be covered by the no-network tests and listed in
  the privacy policy and store declarations (Constitution III, "Needed for app functionality" and
  "Content the user opens").
- **FR-071**: Feed addresses, show and episode titles, file addresses and credentials MUST never be
  logged or sent in diagnostics (Constitution X).
- **FR-072**: Every failure (feed unreadable, sign-in rejected, file unplayable, offline) MUST be
  explained in plain words with what the user can do (try again, update sign-in, open in browser),
  never shown as success and never leaving a blank screen.

**Platforms**

- **FR-080**: The rules for reading feeds, matching episodes across checks, new/in-progress/finished
  state and what a check keeps or removes MUST be defined once and verified by shared tests
  (Constitution IV), so both platforms behave the same.
- **FR-081**: iOS and iPadOS are delivered first (User Stories 1–5); Android follows with the same
  behaviour (User Story 6). The feature is complete only when both are.

### Key Entities

- **Show**: a Library item for a whole podcast or blog. Has its feed address, type (podcast or
  blog), title, author, description, artwork, web page, when it was last checked and whether that
  check failed, whether it needs a sign-in, and the usual item state (saved time, deleted mark).
- **Episode**: one episode or post in a show. Has the publisher's identifier for it (used to match
  it across checks), title, description or text, date, length, file address and type (audio or
  video) if any, web page, artwork, whether it's new, whether it's still in the feed, and the
  usual playback state (unplayed, in progress with position, finished) and engagement history.
- **Feed credentials**: a username and password belonging to one show, kept in the platform's
  secure store and never in the library database or export.
- **Engagement event** (existing): gains events recorded against an episode, so its show can be
  found from it.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: A user can add a podcast by its feed address and start playing an episode in under 30
  seconds from tapping "Add", on a typical connection.
- **SC-002**: 95% of a test set of at least 50 real public feeds (popular podcasts and blogs, RSS
  and Atom) are added successfully with the right type, title, artwork and episode list.
- **SC-003**: The show's screen shows its known episodes within 1 second of tapping the show,
  online or offline; a show with 1,000 episodes scrolls with no visible jank on a mid-range device.
- **SC-004**: Playback resumes within 5 seconds of where the user left it in 100% of tests,
  including after the app was closed by the system.
- **SC-005**: Audio keeps playing for a full one-hour episode with the screen locked, and the lock
  screen controls work throughout.
- **SC-006**: In the no-network tests, a show's requests go only to its feed's addresses, carry no
  MeTime identifier, and carry credentials only to the feed's own server over an encrypted
  connection; no credential appears in exports, logs or diagnostics.
- **SC-007**: In usability testing, at least 9 of 10 people can tell a show from a single episode
  in the Library at a glance, and find and play a chosen episode without help.
- **SC-008**: After a failed check (offline, server down), 100% of already known episodes, progress
  and history are still there.
- **SC-009**: The same 50-feed test set gives the same episodes, order and states on iOS and
  Android.
- **SC-010**: All new screens and the player pass the platform accessibility checks (screen
  reader, largest text sizes, contrast in light and dark) on phones and tablets.

## Assumptions

- **Phased platforms**: iOS/iPadOS first, then Android, as the user asked. This is a delivery
  order within one feature, not a platform limitation; the plan records it against Constitution IV
  and the feature isn't complete until Android ships (FR-081).
- **Streaming only**: episodes stream; downloading them to play offline is the later downloads
  feature (roadmap). Offline, the show's list works and playing explains it needs a connection.
- **No queue**: one episode plays at a time; Up next and sleep timers are later features
  (roadmap: Playback, Up next). Since 2026-12-11 (Android; iOS with feature 006 Phase 9) an
  episode that ends is followed by its show's next newer unfinished episode while "Play next
  automatically" is on (Settings, on by default; `Listening.nextAfter`).
- **Checks while MeTime is open only**: feeds are checked when a show is added, opened or
  refreshed, and when the Library is shown if the show was last checked more than 4 hours ago (a
  default the plan may tune). A card's "new" count can be out of date while MeTime is closed.
  Background refresh can come later (for example with downloads).
- **Reader**: blog posts are shown from the feed's own text; feeds that give only summaries show
  the summary, with the web page one tap away.
- **No notifications** for new episodes (no engagement nudges, Constitution VI); new counts show
  in the app only.
- **Sign-in type**: username and password sent the standard way web servers ask for them (basic
  and digest sign-in). Other sign-in schemes (accounts on a creator platform, one-time codes) are
  out of scope; feeds with a key in their address work without credentials.
- **Private addresses in exports**: a show's feed address is part of the library and is exported
  like any saved address; since some private feeds put a key in the address, the export flags such
  shows so the user knows the file holds a private address. Credentials are never exported.
- **Directories**: only podcast directories that publish a show's feed address publicly (at least
  Apple Podcasts, through its public lookup) can be turned into a show; shows only available inside
  a closed app (for example Spotify exclusives) are saved as links as today.
- **Network rules**: fetching a show's feed, artwork and episode files is "needed for app
  functionality" and, for playback, "content the user opens" (Constitution III v2.3.0); requests go
  only to the addresses in the feed (and, for directory links, the directory's public lookup). No
  amendment is expected.
- **Schema**: shows and episodes need new stored data; the plan defines the migration and its
  fixture database (CLAUDE.md, Data durability).
- **Engagement**: listening time in MeTime's own player can be measured rather than estimated,
  unlike source players (feature 004), because MeTime plays the file itself.
- **Episode identity**: episodes are matched across checks by the publisher's identifier for them,
  falling back to their file or web address when the feed gives none.
