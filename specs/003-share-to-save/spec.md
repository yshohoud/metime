# Feature Specification: Save from other apps, and delete items

**Feature Branch**: `003-share-to-save`

**Created**: 2026-11-30

**Status**: Draft

**Input**: User description: "Sharing an item from another application and saving it to the local library then seeing it there"

## Clarifications

### Session 2026-11-30

- Q: Which apps must sharing work from? → A: Various apps, at least YouTube, Facebook, Instagram,
  TikTok, X, Spotify and a web browser, on both platforms; each is tested (User Story 4).
- Q: Which case is primary? → A: Sharing while online is the primary use case (User Story 1);
  sharing offline is secondary but must also work (User Story 2).
- Q: Is deleting items in this feature? → A: Yes. The user can delete an item from the Library
  (User Story 6); feature 002 left removing items to a later iteration.
- Q: What happens to an item's history and Insights when it's deleted? → A: They are kept, so
  Insights stay accurate. Deleting marks the item as deleted: it no longer shows anywhere in the
  app's UI, but it and its history (saved, opened, finished, time spent) are still counted in
  Insights. This replaces feature 001's data-model rule that deleting an item deletes its history.
- Q: When are items marked as deleted removed from the library for good? → A: Only after
  Insights have aggregated their history, so removal never changes Insights. When and how is
  decided by the Insights feature (TODO there); until then, items marked as deleted stay on the
  device.
- Q: When someone saves from another app and doesn't open MeTime, when are the item's details
  looked up? → A: Straight after the save, even if MeTime isn't open (in the background, within
  each platform's limits), with retries in the background and whenever MeTime opens.
- Q: Instagram, Facebook, X and Threads only give out a post's title and picture to signed-in
  users or with an API key. What does MeTime do for them? → A: Avoid a poor experience
  (Constitution v2.2.0): use what the sharing app handed over with the share, the operating
  system's own link-preview services where the platform has them, and the source's own public
  embed pages, with no key and no sign-in; only then fall back to the shared text and the kind's
  placeholder. An embed service of MeTime's own, calling each app's API with its keys, is a
  future TODO (`docs/roadmap.md`). (Revises the earlier answer "best effort from the public page
  only".)
- Q: Does MeTime record which app an item was shared from? → A: Yes, best effort. MeTime tries to
  identify the sharing app from what the platform reports (where it does), the item's address and
  other details of the share; when it can't tell, it records "unknown".
- Q: Should the confirmation after sharing include buttons? → A: No. Confirmation only: it closes
  by itself, is easy to see but as little disruptive as possible, and follows each platform's own
  idiom for a brief confirmation.
- Q: When a link already in the library is shared again, what happens? → A: The item moves to the
  top as if just saved, and Insights count the repeat share as another save. The brief notice
  says "Item was already in MeTime".

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Save something from another app while online (Priority: P1)

The primary case. The user is online, watching a video, listening to a podcast or reading an
article in another app (or in the browser). They tap that app's Share button and choose MeTime.
MeTime saves the item on the device, confirms briefly and hands them straight back to the app they
were in. Within seconds, without opening MeTime, the item's title, picture and length (or reading
time) are found and kept with it, so when they next open the Library the item is at the top and
looks complete.

**Why this priority**: Capture is the moment that matters most (Constitution II), and most shares
happen online. A save that lands as a bare address isn't what users expect from a modern app.

**Independent Test**: On each platform, online, share an article from a browser and a video from
YouTube to MeTime without opening it. Each share is confirmed in under a second with no further
tap; 10 seconds later, open MeTime: both items are at the top with their title and picture.

**Acceptance Scenarios**:

1. **Given** another app showing a link and a connection, **When** the user shares it and picks
   MeTime, **Then** the item is saved without any further step and MeTime confirms "Saved to
   MeTime" within a second (no more than two taps after tapping Share).
2. **Given** an item was just saved online, **When** its details are found, **Then** its title,
   picture and length (or reading time) are kept with it and appear on its card in the Library,
   whether or not MeTime was opened after the share (SC-004).
3. **Given** a share containing text with a link in it (for example "Watch this: https://…"),
   **When** it is shared to MeTime, **Then** the link is saved as the item and the shared text is
   kept with it.
4. **Given** the user shared a title with the link, **When** details arrive, **Then** the item's
   title is the looked-up title; the shared text stays with the item.
5. **Given** a link from a source MeTime doesn't recognise, **When** it is shared, **Then** it is
   saved as a generic link, never rejected (Constitution II), with details from its own page.
6. **Given** the save fails (for example the device is out of storage), **When** the user shares,
   **Then** MeTime says plainly that the item was not saved and what they can do; it never shows
   a failed save as saved (Constitution XI).
7. **Given** MeTime has never been opened, **When** the user shares to it, **Then** the item is
   saved and is in the library when they first open the app, with first-launch setup still
   happening without extra steps (feature 001 edge case).

---

### User Story 2 - Save while offline (Priority: P1)

Secondary but required. The user shares something with no connection (on a plane, in the
underground, with mobile data off). The save works exactly the same way, and the details fill in
by themselves once the device is back online. If a source can't be reached even when online, the
item stays saved and the details are tried again later.

**Why this priority**: Me time often happens offline, and a save must never depend on the network
(Constitution I and II). It comes after the online case because it's less common.

**Independent Test**: Airplane mode on, share a link from a browser: confirmed in under a second,
and the Library shows the item with a readable address and the kind's placeholder. Airplane mode
off: the title and picture fill in without the user doing anything. Repeat with a source that
returns an error: the item stays saved and is retried later.

**Acceptance Scenarios**:

1. **Given** the device is offline, **When** the user shares a link to MeTime, **Then** the item is
   saved and confirmed the same way as online; nothing about the save waits for the network.
2. **Given** an item was saved offline, **When** the device next has a connection, **Then** its
   details are looked up and fill in, in the background or when MeTime opens (SC-005).
3. **Given** the source can't be reached, is slow or returns something unusable, **When** the
   lookup fails, **Then** the item stays in the library with what's known, and the lookup is
   tried again later, a limited number of times.

---

### User Story 3 - See the saved item in the Library (Priority: P1)

After saving, the user opens MeTime (or returns to it) and finds the item at the top of the
Library, recognisable at a glance: its kind, where it came from, and its title.

**Why this priority**: A save the user can't find again is as bad as a lost save. This closes the
loop between capture and the Library (feature 002).

**Independent Test**: Share a YouTube link, a podcast episode link and an article link, open
MeTime, and check all three are at the top of the Library, newest first, each with the right kind
and source icon and a title; repeat with the Library already open in split view.

**Acceptance Scenarios**:

1. **Given** the user just saved an item, **When** they open the Library, **Then** the item is at
   the top (newest first, feature 002 FR-002).
2. **Given** the Library is already open in MeTime (for example on a tablet in split view),
   **When** the user saves an item from another app, **Then** the item appears at the top without
   the user refreshing or leaving the screen (feature 002 FR-004), and its details fill in on the
   card when they arrive.
3. **Given** a link from a recognised source (YouTube, TikTok, Instagram, Facebook, X, Threads,
   Spotify, a podcast app, a website), **When** it is saved, **Then** the Library shows that
   source's icon and the right kind (video, podcast episode, article or link) straight away,
   before any details are fetched.
4. **Given** an item whose details haven't arrived yet, **When** it appears in the Library,
   **Then** it shows what's known: the shared title if one came with the share, otherwise the
   link's address in a readable form, and the kind's placeholder picture.

---

### User Story 4 - Works from the apps people actually share from (Priority: P1)

Sharing works the same way whichever app the user is in: video and social apps, music and
podcast apps, browsers, and reading or messaging apps. Each of these apps shares in its own way
(a bare link, a link with a title, a sentence with a link in it, a short or redirecting link), and
MeTime saves the right item every time.

**Why this priority**: Saving only from a browser isn't enough. People find things inside YouTube,
TikTok, Instagram and Spotify, and sharing from there is the main way items reach MeTime.

**Independent Test**: On a phone with each platform's current version of every app in the table
below, online, share a video, post, episode or article from each app to MeTime, and check the item
is saved with the right source, kind and address, gets its title and picture, and that sharing the
same thing again is recognised as already saved.

| App | What's shared | Expected item |
|-----|---------------|---------------|
| YouTube | a video, a Short | YouTube video |
| Facebook | a video, a post with a link | Facebook video or post; the linked page when the post shares a link |
| Instagram | a Reel, a post | Instagram video or post |
| TikTok | a video | TikTok video |
| X | a post, a post with a video | X post or video |
| Spotify | a podcast episode, a track | Spotify podcast episode, or a link for a track |
| Web browser (Safari and Chrome on iOS; Chrome and the device's own browser on Android) | any page | article or link from the site's source |

**Acceptance Scenarios**:

1. **Given** each app in the table, **When** the user shares an item from it to MeTime, **Then**
   the item is saved with the expected source and kind, and confirmed.
2. **Given** an app shares a short or redirecting link (for example a TikTok or Spotify short
   link), **When** it is saved, **Then** the item is saved at once with that link, and is
   recognised as the same item as its full address for duplicates (User Story 5) once known.
3. **Given** an app wraps the real link in its own outgoing-link address (for example a social
   app's "leaving this app" link), **When** it is shared, **Then** MeTime saves the real link
   where it can read it from the wrapper, without contacting the wrapping app's servers.
4. **Given** an app not in the table (a news app, a messaging app, a podcast player), **When** it
   shares a link or text containing one, **Then** the item is saved like any other link.

---

### User Story 5 - Sharing something already saved (Priority: P2)

The user shares a link they've already saved, perhaps in a different form (a short link, the
mobile site, a link with tracking tags). MeTime recognises it and doesn't create a second copy.

**Why this priority**: People often save the same thing twice. Duplicates clutter the Library and
split progress and notes across two copies.

**Independent Test**: Save a YouTube video by its full address, then share the same video's short
link, and check the Library still has one item for it, moved to the top, and the second share was
confirmed as already saved.

**Acceptance Scenarios**:

1. **Given** an item is already in the library, **When** the user shares the same link again,
   **Then** no second item is created and the brief notice says "Item was already in MeTime".
2. **Given** an item already in the library, **When** it is shared again, **Then** it moves to the
   top of the Library as if just saved, keeps its progress, notes and details, and Insights count
   the repeat share as another save.
3. **Given** a recognised source's short or alternative link for something already saved (for
   example a short video link, or the mobile site's address), **When** it is shared, **Then** it
   is recognised as the same item.

---

### User Story 6 - Delete an item (Priority: P2)

The user no longer wants something in their library. From the Library they delete it; it
disappears straight away, and they can undo for a few seconds in case they deleted the wrong one.

**Why this priority**: Once saving is easy, libraries fill with things the user changes their mind
about, or saved by mistake. Without delete, a wrong save stays forever.

**Independent Test**: Save an item, delete it from the Library, check it's gone; undo and check
it's back exactly as it was. Delete again without undoing, restart the app, and check it's gone
from the Library and from the export's library items, while the time spent on it still counts in
Insights.

**Acceptance Scenarios**:

1. **Given** an item in the Library, **When** the user opens its actions (long press or the
   platform's context menu) and chooses Delete, **Then** the item disappears from the Library at
   once and MeTime offers Undo.
2. **Given** the user just deleted an item, **When** they choose Undo while it's offered, **Then**
   the item is back in the same place with its progress, notes, history and details unchanged.
3. **Given** the user doesn't undo, **When** the undo offer ends, **Then** the item stays marked as
   deleted (hidden everywhere in the app) and kept complete, with its details, notes, playlist
   entries and history.
4. **Given** the user spent time on an item, finished it, or saved it this month, **When** they
   delete it, **Then** Insights show the same totals as before the delete (time spent, items
   finished, items saved, and breakdowns by kind, source and topic).
5. **Given** a screen reader, **When** the user focuses an item, **Then** Delete is available as an
   action on the item, and Undo is announced and reachable.
6. **Given** an item that came from the user's own folder, **When** it is deleted, **Then** only
   the library entry is removed; the file is never touched (Constitution, Local folders).
7. **Given** a deleted item, **When** the user later shares the same link again, **Then** it is
   saved as a new item, not reported as already saved; the old item's history stays counted
   separately and is not joined to the new one.

---

### Edge Cases

- **Nothing to save**: a share with no web link (plain text without a link, an image, a file):
  MeTime says it can only save links for now and saves nothing. The share never fails silently.
- **Sharing app can't be identified** (for example a YouTube link shared from a messaging app on
  a platform that doesn't report the sharing app): the item is saved as normal and its sharing
  app is recorded as unknown or as a guess marked as such; it is never a reason to delay or fail
  the save.
- **Signals disagree** (the platform reports one app, the address suggests another): what the
  platform reports wins; the address is only used when the platform reports nothing.
- **Several links in one share**: the first link is saved as the item and the whole shared text is
  kept with it.
- **Unsafe or unusable links**: anything that isn't a web (`http`/`https`) address, or is
  malformed or excessively long, is not saved as a link; MeTime tells the user it can't save it.
- **Very long shared text or title**: titles are trimmed to the library's title limit; shared text
  is kept up to a generous limit and trimmed beyond it, never rejected.
- **Library unavailable**: the library is being erased, is damaged, or is being upgraded when the
  user shares: the save is either completed safely once the library is ready, or the user is told
  plainly it wasn't saved. A share is never lost while appearing saved.
- **App opened straight after sharing**: the item is there; the save never needs MeTime to be
  opened.
- **Two shares in quick succession** (including the same link twice): each is saved once, in
  order; the second of a duplicate is reported as already saved.
- **Share while MeTime is running in the background**: the item appears in the Library when the
  user returns, in the right position, without jumping the list.
- **Looked-up details are hostile or wrong** (script in a title, an enormous picture, a page
  claiming to be a different site): details are treated as untrusted, shown as plain text, size
  limited, and never change the item's address (Constitution X).
- **The link redirects**: the item keeps the address the user shared; details come from where the
  link leads.
- **Device locked or low on memory during a share**: the save completes or reports failure; it
  never leaves a half-saved item.
- **App update changes how an app shares**: a share in a form MeTime doesn't expect still saves
  the first web link in it as a generic link (never rejected); only the source and kind may be
  less specific.
- **App closed during the undo offer**: the delete completes; the item does not come back on the
  next launch.
- **Several deletes in a row**: each can be undone while its offer is shown; undoing one never
  restores another.
- **Delete while details are being looked up**: the lookup's result is discarded and never brings
  the item back.
- **Delete while the same link is being shared**: the share is saved as a new item; the two never
  merge into a half-deleted item.
- **Delete fails** (for example a storage error): the item stays in the Library and the user is
  told it wasn't deleted (Constitution XI).
- **Deleting the last item**: the Library shows its empty state (feature 002 FR-003); Insights
  still show the kept history.
- **Insights point to a deleted item**: where Insights trace a figure back to its items
  (Constitution VI), a deleted item is shown as "Deleted item" with its kind and source, never
  its old title or address.
- **Erase all data**: kept history from deleted items is erased with everything else (feature
  001).

## Requirements *(mandatory)*

### Functional Requirements

**Receiving a share**

- **FR-001**: MeTime MUST appear as a destination in each platform's share sheet for shared web
  links and for shared text containing a web link, using the platform's own share mechanism
  (Constitution IV).
- **FR-002**: Choosing MeTime MUST save the item with no further required step: no more than two
  taps after the user taps Share (Constitution II).
- **FR-003**: MeTime MUST take the first web (`http`/`https`) link in the share as the item's
  address, and keep any other shared text (including a shared title or subject) with the item.
- **FR-004**: A share with no usable web link MUST NOT create an item; MeTime MUST tell the user
  in plain language that it can only save links, and why this one couldn't be saved.

**Saving**

- **FR-005**: The item MUST be saved to the library on the device before anything is sent over the
  network, and the save MUST NOT depend on a network connection (Constitution II).
- **FR-006**: MeTime MUST confirm every share visibly: "Saved", "Item was already in MeTime", or a
  plain failure message with what the user can do. The confirmation MUST appear within 1 second on a
  mid-range device and then return the user to the app they shared from without them having to
  dismiss it.
- **FR-006a**: The confirmation MUST have no buttons and close by itself. It MUST be easy to notice
  but as little disruptive as possible: brief, no full-screen takeover, no sound, and nothing the
  user must tap. It MUST use each platform's own idiom for a brief confirmation (for example a
  short system-style message on Android, a compact sheet or banner in the share flow on iOS) and
  MUST be announced to screen readers. A failure message stays up long enough to read (at the
  largest text size and with a screen reader) before closing.
- **FR-007**: The save MUST be all-or-nothing: either the item (with its shared text) is in the
  library, or nothing is and the user was told. A failure is never shown as success
  (Constitution XI).
- **FR-008**: MeTime MUST work out the item's source and kind from its address for recognised
  sources (YouTube, TikTok, Instagram, Facebook, X, Threads, Spotify, podcast apps and hosts,
  RSS feeds) and save any other address as a web link or article from an unrecognised source; no
  link is rejected for its source (Constitution II).
- **FR-009**: Until details arrive, the item's title MUST be the shared title when the share
  included one, otherwise a readable form of its address.
- **FR-010**: Saving MUST work whether or not MeTime has ever been opened, and whether or not it is
  running.

**Duplicates**

- **FR-011**: Sharing an address that matches an item already in the library MUST NOT create a
  second item. Two addresses match when they are the same after removing tracking-only parts
  (for example `utm_` tags) and, for recognised sources, when they point to the same video,
  episode or post in another form (short links, mobile addresses).
- **FR-012**: A repeated share MUST move the existing item to the top of the Library as if just
  saved, keep its progress, notes and details, add any new shared text, record another save in
  the item's history (so Insights count it as a save), and show "Item was already in MeTime" on
  the brief notice (FR-006a).

**Seeing it in the Library**

- **FR-013**: A saved item MUST appear at the top of the Library the next time the user looks, and
  immediately if the Library is already open (feature 002 FR-002, FR-004).
- **FR-014**: A just-saved item MUST show its source icon, kind placeholder and title straight
  away, then its details as they arrive, without the list jumping (feature 002 FR-004).

**Details lookup**

- **FR-015**: After saving, MeTime MUST start looking up the item's details (title, picture,
  length, word count for articles) straight away, even if MeTime isn't open, in the background
  within each platform's limits. The lookup MUST NOT delay or block the save or the confirmation,
  and MUST NOT need the user to open MeTime. Details come from, in order of preference:
  1. what the sharing app handed over with the share (a preview picture or title), kept on the
     device at the moment of saving, with no request;
  2. the source's own public details service or embed page for the item, where it has one;
  3. the operating system's own link-preview service, where the platform has one;
  4. the item's own page.
  Later steps fill in only what earlier ones didn't provide.
- **FR-015a**: A preview picture handed over by the sharing app MUST be copied into MeTime's own
  storage when the item is saved (the sharing app's permission to read it is temporary), reduced
  to card size, kept with the item, counted in Settings → Storage, included in phone transfer on
  both platforms and in iCloud backup, and removed by Erase all data. Android's cloud backup
  leaves kept pictures out (Android stops backing up an app at all above 25 MB, which pictures
  would reach); after such a restore, missing pictures are looked up again. Copying it MUST NOT delay the confirmation
  beyond the 1-second budget; if it can't be done in time, it is skipped.
- **FR-015b**: All looked-up details (title, length, word count, author) MUST be stored with the
  item as soon as they're found, and the item's picture MUST be downloaded once and kept with the
  item under the same rules as FR-015a, whatever the source. Once kept, an item's picture and
  details never depend on the source still offering them, and they show offline. Items in the
  library before this feature that have a web picture get it kept the first time their card is
  shown (the request the Library already makes for an on-screen card, Constitution III), not by
  a bulk download. Until an item's picture is kept (for example while its download is being
  retried), the Library shows it through the picture cache (feature 002 FR-009a).
- **FR-016**: If the lookup can't complete (offline, error, timeout, unusable response), the item
  MUST stay saved with what's known and the lookup MUST be retried later, in the background and
  whenever MeTime opens, with growing waits and a limited number of attempts. Items whose lookup
  has finally failed stay in the library with what they have.
- **FR-017**: Lookups MUST have time limits and size limits, and MUST NOT run while the user has
  no connection.
- **FR-017a**: For sources that only give details to signed-in users or with an API key
  (Instagram, Facebook, X, Threads), MeTime MUST try every option in FR-015 that the platform has,
  using the source's public embed pages, with no sign-in, no key and no other company's preview
  service. When none yields a picture, the item keeps the best title found (else the shared
  text, else the readable address) and the kind's placeholder picture, and the lookup is marked
  finished, not failed, so it isn't retried pointlessly. (2026-12-09: a Facebook post's own page on
  www.facebook.com gives its Open Graph title and picture to signed-out requests, so it's read too;
  Facebook's login and other signed-out pages are never used. See contracts/details-lookup.md.)
- **FR-018**: Looked-up details MUST be treated as untrusted: shown as plain text only, checked
  and size-limited before they are kept, and never allowed to change the item's address
  (Constitution X).

**Privacy**

- **FR-019**: Nothing about a share or a saved item MUST leave the device except the details
  lookup, which MUST go only to the item's own address, the source's own public details service or
  embed page for the item, or the operating system's own link-preview service (given only the
  item's address), with no cookies, no referrer and no install or account identifier, and
  nothing the user wrote (Constitution III v2.2.0, needed for app functionality). Crash reports and diagnostics follow feature 001 and MUST NOT include the
  address, title or shared text.
- **FR-020**: The details lookup MUST be listed in the privacy policy and the store privacy
  declarations where it counts as data collection, and MUST be covered by the no-network tests
  (only these requests are made).
- **FR-021**: Logs MUST NOT contain the shared address, title or text (Constitution X).

**Platform and quality**

- **FR-022**: The share flow MUST look native on each platform, follow the system light and dark
  theme, support screen readers and the largest text size, and display its messages in the
  device's language.
- **FR-023**: Each platform MUST have at least one automated end-to-end or integration test that
  shares a link into MeTime and finds the item in the library (Constitution V).

**Sharing from various apps**

- **FR-024**: Sharing MUST work from any app that shares a web link or text containing one, and
  MUST be verified on both platforms with at least YouTube, Facebook, Instagram, TikTok, X,
  Spotify and a web browser (User Story 4 table).
- **FR-025**: MeTime MUST handle each form those apps share in: a bare link, a link with a title
  or subject, text with a link in it, and short or redirecting links. A short link is saved at
  once as shared; it is matched to its full address for duplicates once that's known (from the
  details lookup).
- **FR-026**: Where a sharing app wraps the real link in its own outgoing-link address and the
  real link is readable from it, MeTime MUST save the real link, working it out on the device
  without contacting the wrapper.
- **FR-027**: Source and kind recognition MUST cover the addresses these apps share, including
  their short-link, mobile and alternative forms (FR-008, FR-011).

**Identifying the sharing app**

- **FR-027a**: MeTime MUST try to identify the app an item was shared from, using, in order: what
  the platform reports about the sharing app (where it does), recognisable traits of the share
  (for example the form of the address or text an app adds), and the item's address (for example
  a YouTube address suggests the YouTube app). It MUST record the result with the item as
  reported, inferred, or unknown, so Insights can say when a figure rests on a guess
  (Constitution VI).
- **FR-027b**: Identifying the sharing app MUST happen on the device during the save, MUST NOT
  delay the confirmation (SC-001), and MUST NOT contact any service.
- **FR-027c**: The sharing app MUST be treated like the rest of the library: kept on the device,
  included in the export and backups, never sent off the device, and never logged
  (Constitution III, X). It's an input to Insights by source app (Constitution VI); this feature
  doesn't show it in the Library.

**Deleting items**

- **FR-028**: Each item in the Library MUST offer Delete through the platform's own way of showing
  an item's actions (long press or context menu, and swipe where that's the platform convention),
  and as a screen-reader action.
- **FR-029**: A deleted item MUST disappear from the Library at once, and MeTime MUST offer Undo for
  a short time (about 10 seconds on Android and 6 on iOS, longer with a screen reader; research
  R10). Undo MUST restore the item exactly as it was: position, progress, notes, playlist entries,
  history and details; if its details or picture were still being looked up, the lookup resumes.
- **FR-030**: Deleting MUST mark the item as deleted, not remove it. When the undo offer ends, or
  the app is closed during it, the delete is final: the item stays marked as deleted and is kept
  complete (title, address, picture reference, shared text, details, notes, playlist entries and
  history), and any pending details lookup for it is cancelled. Its picture may drop out of the
  picture cache like any other. The delete is all-or-nothing; a failed delete leaves the item in
  place and tells the user (Constitution XI).
- **FR-031**: Deleting an item from the user's own folders MUST remove only the library entry and
  never touch the file.
- **FR-032**: An item marked as deleted MUST NOT appear anywhere in the app's UI (Library,
  playlists, item counts, later search) or among the export's library items, and sharing its link
  again MUST save it as a new item.
- **FR-033**: Deleting MUST NOT send anything off the device.
- **FR-034**: Deleting an item MUST NOT change Insights. An item marked as deleted, with its
  history (saved, opened, finished, time spent, including whether each figure is estimated) and
  the details Insights count by (kind, source, topic, length), MUST still be counted, so every
  Insights total and breakdown is the same before and after the delete.
- **FR-035**: Where Insights list the items behind a figure, an item marked as deleted appears as
  "Deleted item" with its kind and source, never its old title or address. This applies from the
  Insights feature, which has no screens yet (recorded with FR-037's TODO in `docs/roadmap.md`).
- **FR-036**: History of items marked as deleted MUST be included in the library export (as
  history without the item's identifying details), and items marked as deleted MUST be removed by
  Erase all data.
- **FR-037**: Items marked as deleted MUST NOT be removed from the library for good in this
  feature. Removing them is allowed only after Insights have aggregated their history, so that
  removal never changes Insights; the Insights feature decides when and how (TODO, recorded in
  `docs/roadmap.md`).

**Out of scope for this feature**: adding a note, playlist or tags while sharing; saving files,
images or plain text without a link; saving from MeTime's own "add link" or paste button;
opening or editing items; selecting and deleting several items at once; a recently-deleted bin;
downloads; showing the sharing app in the Library; syncing saves or deletes across devices.

### Key Entities *(include if feature involves data)*

- **Saved item** (feature 001's data model): gains its address, source, kind, shared title and
  saved time from the share; its details-lookup status (pending, done, failed) tracks
  Constitution II's "save first, then enrich". Already exists; this feature writes and deletes
  it. Deleting marks it as deleted and keeps everything about it.
- **Item marked as deleted**: a saved item the user deleted. Hidden from the app's UI and the
  export's library items, but kept complete (details, notes, playlist entries, history) and still
  counted in Insights. Stays on the device until the Insights feature removes it after
  aggregating its history, or until Erase all data.
- **Pending delete**: an item the user has deleted while Undo is still offered. Hidden from the
  Library; restored by Undo, or made final when the offer ends or the app closes.
- **Sharing app**: the app the item was shared from (for example YouTube, a browser, a messaging
  app) or unknown, with how it was known: reported by the platform, inferred, or unknown. Stored
  with the item on the device only.
- **Shared preview picture**: a picture the sharing app handed over with the share, copied into
  MeTime's storage at card size and used as the item's picture until a better one is found.
- **Shared text**: any text that came with the share besides the address (a title, a message from
  the sharing app). Kept with the item so nothing the user shared is lost; it is not a note the
  user wrote, and it is never sent off the device.
- **Details lookup**: a pending or retried attempt to fetch an item's details, with its number of
  attempts and when to try next. Exists only on the device.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: On a mid-range device, a share to MeTime is confirmed within 1 second of choosing
  MeTime in 95% of saves, online or offline.
- **SC-002**: Saving takes no more than two taps after tapping Share, on both platforms.
- **SC-003**: In a test of 1,000 shares (online, offline, across sources, including failures
  injected during the save), no share confirmed as saved is missing from the library, and no share
  creates more than one item.
- **SC-004**: With a connection, whether or not MeTime is opened after the share: 90% of items
  from YouTube, TikTok, Spotify, podcasts and websites have a title and picture within 10 seconds
  of being saved; 70% of public Instagram, Facebook, X and Threads items have a title and picture
  within 10 seconds, and every such item has a title. The
  app matrix (User Story 4) measures both on each platform.
- **SC-005**: Items saved offline get their details within 1 minute of MeTime running with a
  connection again, or at the platform's next background opportunity with a connection if MeTime
  isn't opened.
- **SC-006**: In usability testing, 90% of test users can save a link from another app and then
  find it in the Library on their first try, without help.
- **SC-007**: With both privacy settings off, saving an item sends nothing off the device except
  the details lookup to the places allowed by FR-019, with no identifiers.
- **SC-008**: The share confirmation, Delete and Undo pass the accessibility audits on both
  platforms (feature 001 SC-004) in light and dark, at the largest text size and in right-to-left
  layout.
- **SC-009**: For every app in User Story 4's table, on both platforms, 100% of test shares are
  saved and confirmed, and at least 95% get the expected source and kind.
- **SC-009a**: For test shares of each app's own content from every app in User Story 4's table,
  the sharing app is recorded correctly (reported or inferred) in at least 90% of shares on each
  platform, and an app is never recorded as reported when it was inferred.
- **SC-010**: Deleting an item takes no more than two taps from the Library, and the item is gone
  from the screen within the same moment (no visible wait).
- **SC-011**: In a test of 500 deletes with random undos and app closures during the undo offer,
  every undone item comes back unchanged, no deleted item (or its title, address or notes)
  remains in the library or the export's library items, and every Insights total and breakdown
  is identical before and after the deletes.

## Assumptions

- **Scope of what can be shared**: web links, and text that contains a web link. Files, images and
  text without a link are a later feature; MeTime explains this when they're shared.
- **No extra step in the share flow**: the save happens as soon as MeTime is chosen. Adding notes
  or playlists during a share is a later feature (notes and playlists don't have a UI yet).
- **Details lookup is in scope**: feature 002 left enrichment to this feature. Lookups go only to
  the places in FR-019 (Constitution III v2.2.0, needed for app functionality). No MeTime server
  and no other company's preview service is involved.
- **Platform difference in lookups** (Constitution IV, documented limitation): iOS has a system
  link-preview service and Android doesn't, so on Android Instagram, Facebook, X and Threads rely
  on what the sharing app handed over and the sources' public embed pages. The same item may
  therefore get a picture on iOS and not on Android; the app matrix records how often.
- **Public embed pages can change**: they're provided for embedding posts on other websites, not
  as a documented details service, so sources may change or remove them. Items already saved are
  unaffected: their details and picture are stored on the device (FR-015b). Only items saved
  after an embed page stops working fall back to the next option; they never fail to save, and
  the parser fixtures and app matrix catch the change.
- **An embed service of MeTime's own** (calling each app's official API with MeTime's keys) is a
  future option recorded in `docs/roadmap.md`; it needs a server, which the constitution only
  allows after its own amendment.
- **Duplicates move to the top and count as a save**: following common save-for-later apps, a
  repeated share bumps the item to the top rather than being ignored, so the user finds it where
  they expect. Each share is a save in Insights, so "items saved" counts saves, not distinct
  items.
- **Tracking-only parts are removed** from saved addresses (well-known tags like `utm_*`), which
  helps duplicate detection and keeps less tracking data. Other parts of the address are kept
  as shared.
- **Retry policy**: lookups are retried with growing waits (for example a few minutes, then hours)
  up to a small number of attempts, in the background and when MeTime next runs with a
  connection. Background work is subject to each platform's limits (the system may delay it to
  save battery), so background timing is best effort. Exact numbers belong in the plan.
- **Sharing app**: platforms differ in what they report about the app that shared (Android
  sometimes names it; iOS generally doesn't), so identification is best effort and often inferred
  from the address on iOS. A YouTube link shared from a browser or messaging app may be recorded
  as shared from YouTube when nothing better is known; this is why each record says whether it was
  reported or inferred.
- **Reading time** uses the word count from the details lookup (feature 002 assumption).
- **Schema**: the saved-item table from feature 001 already has the fields needed (address,
  source, kind, title, picture, length, details-lookup status, source-specific details, saved
  time). If shared text or lookup retry state needs new storage, that's a schema change with a
  fixture database (CLAUDE.md).
- **App list**: the apps in User Story 4 are the minimum tested set; their current store versions
  at the time of testing are used. Apps change how they share, so the list is retested before
  each release that touches sharing.
- **Undo instead of a confirmation question**: following common mobile apps, deleting one item
  acts at once with Undo, rather than asking "Are you sure?". Erase all data (feature 001) keeps
  its confirmation.
- **Deleting keeps history**: deleting an item is about tidying the library, not rewriting what
  the user did, so its history stays and Insights stay accurate. Removing history is a separate,
  deliberate action in the later Insights feature (Constitution VI: users can edit or delete
  engagement history). There is no recently-deleted bin in this feature.
- **Schema change**: marking items as deleted, and letting a link be saved again while a deleted
  item with the same address is kept (addresses need only be unique among items not marked as
  deleted), is a schema change: it needs a migration that keeps every existing row and a fixture
  database (CLAUDE.md, Constitution V). Because the item is marked rather than
  removed, its history keeps pointing to it and feature 001's "delete history with the item" rule
  never fires.
- **Permanent removal is a TODO for the Insights feature**: items marked as deleted accumulate on
  the device until then, complete, so a later feature could offer a "recently deleted" view.
  Like the rest of the library, they are included in the platform's backups and phone transfer
  (Constitution III) and removed by Erase all data. Clearing a deleted item's details earlier was
  considered and deferred.
- **Pictures are kept for every item** (FR-015b): treating every source the same is simpler and
  means pictures never go missing offline. A kept picture is card-sized (about 50–150 KB), so a
  10,000-item library uses roughly 0.5–1.5 GB, shown in Settings → Storage and included in the
  phone's backups with the library.
- **Reference devices and performance budgets** are those of feature 001.
