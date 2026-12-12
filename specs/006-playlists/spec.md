# Feature Specification: Playlists

**Feature Branch**: `006-playlists`

**Created**: 2026-12-08

**Status**: Draft

**Input**: User description: "Adding support for creating and managing Playlists with content from across apps. Modeled after Youtube Playlists. Items can be added from the Library. After sharing an item, the "Saved to Me Time" confirmation will have a button to add the just-saved item to a playlist. Default is item is not saved to any playlist. When playing a play list, items play one after another when played using the MeTime in-app player. Users can re-order playlist items, delete items from playlist, and delete playlists."

## Clarifications

### Session 2026-12-08

- Q: What happens when a playlist reaches an item MeTime can't play itself (an article, a post)?
  → A: It opens in MeTime's viewer for that item (reader, in-app browser, embedded post) and the
  playlist waits there until the user taps Next (Story 2, FR-045).
- Q: What from a show (a podcast or blog) can go into a playlist? → A: Single episodes or posts,
  added from the show's screen; not a whole show (Story 1, FR-014).
- Q: Which platform first? → A: Android first until it's right, then iOS; done only when both
  work (Context, FR-052).
- Q: What happens when a playlist reaches a saved YouTube playlist (a Library item that is a whole
  YouTube playlist)? → A: For now, like an article: it opens as it does from the Library (in-app
  browser or the YouTube app) and the playlist waits for Next (FR-045, Edge Cases).
- Q: Where does Play start on a playlist already partly gone through? → A: Where the user left off
  (the item they were on, or else the first unfinished item), and finished items are skipped when
  playing through; they stay in the list, marked finished. "Play from the beginning" plays every
  item, finished ones included (Story 2, FR-040, FR-042).
- Q: Should items in a playlist follow "Open items in their source app"? → A: Yes. An item opens
  as it does from the Library; when it goes to its source's app (for example YouTube), the playlist
  waits until the user comes back to MeTime and taps Next (Story 2, FR-041).

## Context

The Playlists tab has been in the app since feature 001, showing a designed empty state (001
FR-003, FR-015d). The constitution already counts organising into playlists as a core feature
that works offline with no account (Principle I), and earlier features prepared for it: export and
erase include playlists (001), and deleting an item keeps its playlist entries for undo (003
FR-029).

This feature makes playlists real, modelled on YouTube's: a named, ordered list of saved items the
user builds and plays through. What makes MeTime's different is that one playlist can mix things
from different apps: a YouTube video, a podcast episode, an article. Items come from the Library,
or straight from the share confirmation just after saving. Nothing is added to a playlist unless
the user adds it.

Playing a playlist plays its items one after another in MeTime's own players (feature 004's
YouTube player, feature 005's audio and video player). Items MeTime can't play itself (an article, a
post) open in MeTime's viewer and the playlist waits there until the user moves on.

**Delivery order**: Android first, as the user chose, until it's right; then iOS. Constitution IV
(parity) still applies: the feature is done only when it works on both platforms. The rules
(ordering, adding, removing, what plays next) are specified once and verified by shared tests, so
iOS follows the same behaviour.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Make a playlist and add saved items to it (Priority: P1)

Someone has saved a few videos and episodes to watch on the weekend. In the Library they choose
"Add to playlist" on a card, create a playlist called "Weekend", and add two more items to it the
same way. In the Playlists tab, "Weekend" shows its name, how many items it has and a picture from
its first item; opening it lists the three items in the order they were added.

**Why this priority**: Without creating playlists and adding to them there is nothing to play,
reorder or delete. It's also useful on its own: a way to group saved things.

**Independent Test**: With a few saved items, add three of them to a new playlist from the Library;
the Playlists tab shows it with 3 items, and opening it shows them in the order added. Works with
the device offline.

**Acceptance Scenarios**:

1. **Given** the Library has items, **When** the user chooses "Add to playlist" on an item,
   **Then** MeTime shows their playlists (most recently changed first) and a "New playlist" choice,
   with a mark on any playlist that already holds this item.
2. **Given** the add choice is shown, **When** the user picks "New playlist", types a name and
   confirms, **Then** the playlist is created and the item is in it, and MeTime confirms briefly
   ("Added to Weekend").
3. **Given** the add choice is shown, **When** the user picks an existing playlist, **Then** the
   item is added at the end of that playlist and MeTime confirms briefly.
4. **Given** an item is already in a playlist, **When** the user picks that playlist again,
   **Then** it isn't added twice, and MeTime says it's already there.
5. **Given** the user has playlists, **When** they open the Playlists tab, **Then** each playlist
   shows its name, its number of items, its total length when known, and the picture of its first
   item (a designed placeholder when it has none or is empty).
6. **Given** the user opens a playlist, **Then** its items are listed in playlist order, each with
   its picture, title, source and length or reading time, as in the Library.
7. **Given** the user has no playlists, **When** they open the Playlists tab, **Then** the empty
   state explains playlists and offers "New playlist" (an empty one, filled later).
8. **Given** a screen reader is on, **Then** "Add to playlist" is an action on each Library item,
   and every control in this story has a label.

---

### User Story 2 - Play a playlist from start to end (Priority: P1)

That evening they open "Weekend" and tap Play. The first video plays in MeTime's YouTube player;
when it ends, the podcast episode after it starts by itself in MeTime's audio player, then the next
item. They can skip to the next or previous item, or start the playlist from any item by tapping
it.

**Why this priority**: Playing items one after another is the point of a playlist and was asked
for explicitly. It shares P1 with Story 1 because a playlist that can't be played is only a list.

**Independent Test**: Make a playlist of a short YouTube video and a short podcast episode; tap
Play: the video plays in MeTime, and when it ends the episode starts by itself. "Next" during the
video skips to the episode. Mark the episode finished and tap Play again: it continues with the
first unfinished item and passes over the finished one.

**Acceptance Scenarios**:

1. **Given** a playlist with items, **When** the user taps Play, **Then** it starts where they left
   off: the item they were on when it last stopped, or else the first unfinished item, in MeTime's
   own player for its kind (YouTube video in the YouTube player, podcast episode in the audio or
   video player). A playlist never played starts with its first unfinished item.
1a. **Given** a playlist, **When** the user chooses "Play from the beginning", **Then** it plays
   from its first item and plays every item in order, finished ones included (each from its
   start).
1b. **Given** some items are finished (played to the end, or marked finished as in feature 004),
   **When** the playlist plays through, **Then** they are passed over, and stay in the list with
   their finished mark. Articles and posts count as finished only when the user marks them.
2. **Given** an item of the playlist is playing, **When** it ends, **Then** the next item starts by
   itself, without a tap, within 3 seconds on a typical connection.
3. **Given** a playlist is playing, **Then** the player shows the playlist's name, the position
   ("3 of 12") and offers Next and Previous; Previous in the first 5 seconds of an item goes to
   the item before, later it goes back to the start of this item.
4. **Given** a playlist is open, **When** the user taps one of its items, **Then** the playlist
   plays from that item (from its start if it was finished), and continues with the unfinished
   items after it.
5. **Given** an item was partly played before, **When** the playlist reaches it, **Then** it
   resumes from where the user left off.
6. **Given** the last unfinished item ends, **Then** playback stops; nothing else starts. **Given**
   every item is finished, **Then** the playlist says so and offers "Play from the beginning"
   instead of Play.
7. **Given** a playlist item MeTime can't play itself (for example an article or an Instagram post)
   **When** the playlist reaches it, **Then** it opens in MeTime's viewer for that item (the
   reader, the in-app browser or the embedded post) with the playlist's position and a Next
   control, and the playlist waits there until the user taps Next (or Previous).
7a. **Given** MeTime is in the background or the screen is locked, **When** the playlist reaches
   such an item, **Then** the playlist pauses at it (the lock screen and media notification show
   it as next, by title), and it opens when the user returns to MeTime.
7b. **Given** "Open items in their source app" is on and the YouTube app is installed, **When** the
   playlist reaches a YouTube video, **Then** it opens in the YouTube app, as it would from the
   Library, and the playlist waits on it. **When** the user comes back to MeTime, **Then** the
   playlist shows that item with Next, and Next plays the next item.
8. **Given** an item can't be played right now (offline, removed by its source, a private video),
   **When** the playlist reaches it, **Then** MeTime says so briefly and goes on to the next item;
   it never stops silently or loops on the failure.
9. **Given** podcast audio is playing from a playlist, **When** the screen is locked or the user is
   in another app, **Then** it keeps playing and the next audio item starts by itself; the lock
   screen, control centre or media notification and headphones offer next and previous.
10. **Given** a YouTube video is next while MeTime is in the background or the screen is locked,
    **Then** it doesn't play in the background (YouTube's rules, 004 FR-022): the playlist pauses
    at that item, and it plays when the user returns to MeTime and taps play.
11. **Given** the user starts something else (a Library item, an episode from a show), **Then** the
    playlist stops at its current item, keeping its place; Play on the playlist continues from
    that item ("Play from the beginning" starts over).

---

### User Story 3 - Add an item to a playlist right after sharing it (Priority: P2)

Someone shares a video from the YouTube app to MeTime. The "Saved to Me Time" confirmation now has
an "Add to playlist" button. They tap it, pick "Weekend", and are back in YouTube. If they ignore
the button, the confirmation closes by itself as it does today and the item is only in the Library.

**Why this priority**: It saves a trip into MeTime for the most common moment of deciding where
something belongs, as asked. It depends on Story 1's playlists and adding.

**Independent Test**: Share a page from Safari or Chrome to MeTime; tap "Add to playlist" on the
confirmation, pick a playlist: the item is in the Library and at the end of that playlist. Share
another and don't tap: it's in the Library and in no playlist.

**Acceptance Scenarios**:

1. **Given** a share was saved, **Then** the confirmation shows "Saved to Me Time" with an "Add to
   playlist" button, and still closes by itself if the user doesn't touch it.
2. **Given** the confirmation is showing, **When** the user taps "Add to playlist", **Then** it
   stays open and shows their playlists and "New playlist"; picking one adds the item, confirms
   ("Added to Weekend") and returns the user to the app they shared from.
3. **Given** the user doesn't tap the button, **Then** the item is saved in the Library and in no
   playlist (the default).
4. **Given** the share's item was already in MeTime ("Item was already in MeTime"), **Then** the
   button is offered too and adds the existing item.
5. **Given** the share failed, **Then** no "Add to playlist" button is shown.
6. **Given** the user has no playlists yet, **When** they tap the button, **Then** they can create
   one there, by name, and the item goes in it.
7. **Given** a screen reader is on, **Then** the confirmation is announced with the button, and it
   stays up long enough to reach the button before closing.
8. **Given** the device is offline, **Then** adding to a playlist from the confirmation still works
   (the item's title may come later, as with any share).

---

### User Story 4 - Reorder and remove items in a playlist (Priority: P2)

Looking at "Weekend", they drag the podcast episode to the top so it plays first, and remove an
article they've changed their mind about. The item stays in the Library; it's only gone from the
playlist.

**Why this priority**: Asked for explicitly, and what keeps a playlist useful as plans change. A
playlist works without it (in the order added), so it follows the P1 stories.

**Independent Test**: In a playlist of 4 items, move the last to the top and remove the second:
the order is as arranged, the removed item is still in the Library, and play starts with the moved
item.

**Acceptance Scenarios**:

1. **Given** a playlist is open, **When** the user drags an item to a new place, **Then** the order
   changes there and then, and is kept (also after closing and reopening MeTime).
2. **Given** a screen reader is on, **Then** each item offers "Move up", "Move down", "Move to top"
   and "Move to bottom" actions, so reordering doesn't need dragging.
3. **Given** a playlist is open, **When** the user removes an item (its actions menu, or swipe
   where that's the platform's convention), **Then** it disappears from the playlist at once and
   MeTime offers Undo for a short time, which puts it back in the same place.
4. **Given** an item was removed from a playlist, **Then** it is still in the Library, and in any
   other playlists it was in.
5. **Given** the playlist is playing, **When** the user reorders it or removes an item that hasn't
   played yet, **Then** playback continues and follows the new order; removing the item that's
   playing goes on to the next item.

---

### User Story 5 - Rename and delete playlists (Priority: P3)

They rename "Weekend" to "Weekend watching", and later delete an old "Road trip" playlist. Its
items stay in the Library.

**Why this priority**: Deleting playlists was asked for; renaming is the companion everyone
expects. Both matter once there are several playlists, so after the stories that make and use them.

**Independent Test**: Rename a playlist: the new name shows everywhere. Delete a playlist of 3
items: it's gone from the Playlists tab, and its 3 items are still in the Library.

**Acceptance Scenarios**:

1. **Given** a playlist, **When** the user chooses Rename and enters a new name, **Then** the new
   name shows in the Playlists tab, the playlist screen, the add choice and the player.
2. **Given** a playlist, **When** the user chooses Delete, **Then** it disappears at once and
   MeTime offers Undo for a short time, which restores it with all its items in order.
3. **Given** a playlist was deleted, **Then** none of its items are deleted from the Library.
4. **Given** the deleted playlist was playing, **Then** playback stops at once; Undo restores the
   playlist but doesn't restart playback.
5. **Given** a screen reader is on, **Then** Rename and Delete are actions on each playlist.

---

### Edge Cases

- **Item deleted from the Library**: it disappears from every playlist it was in. Undoing the
  delete puts it back in those playlists in the same places (003 FR-029 already keeps its entries).
  A playlist whose every item was deleted stays, empty.
- **Show episodes**: single episodes or posts are added from a show's screen (FR-014); a whole show
  can't be added, and a show's card in the Library doesn't offer "Add to playlist". Removing a
  show from the Library removes its episodes from playlists, restored if the removal is undone.
  An episode its feed no longer lists stays in playlists while MeTime still has it (feature 005
  keeps episodes it has seen).
- **Saved YouTube playlists**: a Library item that is a whole YouTube playlist (feature 003, its own
  kind) can be added like any item. When playback reaches it, it opens as from the Library and the
  playlist waits for Next (FR-045); its videos are not played one by one in this feature. Where
  both appear, MeTime's playlists and the item's "YouTube Playlist" label stay distinct in wording.
- **Empty playlist**: shows its own empty state with how to add items; Play isn't offered.
- **Names**: a name is required, up to 100 characters, trimmed; two playlists may not have the same
  name (ignoring case), and MeTime says so instead of creating a second.
- **Very long playlists**: up to 5,000 items per playlist (YouTube's limit); adding beyond that
  explains the limit. Many playlists (hundreds) stay quick to scroll.
- **Same item in several playlists**: allowed; each playlist keeps its own place for it. Progress
  is per item, so finishing an item in one playlist shows it finished in the other.
- **Item still being looked up** (no title or picture yet): it's added and shown as it is in the
  Library, and fills in when the lookup finishes.
- **Unavailable item** (a missing local file, a removed video): stays in the playlist, marked as in
  the Library, and is passed over when playing (Story 2, scenario 8).
- **Share confirmation timing**: the user taps "Add to playlist" just as the confirmation is
  closing: the tap wins; the confirmation never closes under the user's finger.
- **Playing a playlist that changes**: covered in Story 4 scenario 5 and Story 5 scenario 4.
- **Export, backup and erase**: playlists, their names and their order are in the export file, and
  come back with the device backup when moving phones (001 FR-027); erasing everything removes them.
- **Large text, dark mode, right-to-left and tablets**: every new screen supports them, like the
  rest of MeTime.

## Requirements *(mandatory)*

### Functional Requirements

**Playlists**

- **FR-001**: Users MUST be able to create a playlist with a name (required, 1 to 100 characters
  after trimming, unique ignoring case), from the Playlists tab and from every "Add to playlist"
  choice.
- **FR-002**: The Playlists tab MUST list all playlists, most recently changed first, each with its
  name, number of items, total length when every item's length is known (otherwise no total), and
  the first item's picture or a designed placeholder.
- **FR-003**: Users MUST be able to rename a playlist (same rules as FR-001) and delete it. Deleting
  MUST offer Undo for a short time (as Library deletion, 003 FR-029) that restores it exactly, and
  MUST NOT delete any of its items from the Library.
- **FR-004**: Playlists MUST work fully offline and without an account, stored on the device
  (Constitution I).

**Adding items**

- **FR-010**: Every Library item MUST offer "Add to playlist" in its actions (long press or context
  menu) and as a screen-reader action. It MUST show the user's playlists, most recently changed
  first, marking those that already contain the item, and offer "New playlist".
- **FR-011**: Adding MUST put the item at the end of the playlist and confirm briefly with the
  playlist's name. An item MUST appear at most once in a playlist; adding it again MUST say it's
  already there and change nothing.
- **FR-012**: Items MUST be in no playlist unless the user adds them; nothing is added
  automatically.
- **FR-013**: A playlist MUST hold up to 5,000 items; adding beyond that MUST explain the limit.
- **FR-014**: Every episode or post on a show's screen MUST offer "Add to playlist", with the same
  choice and rules as FR-010 and FR-011. A whole show MUST NOT be addable.

**From the share confirmation**

- **FR-020**: The share confirmation for a saved (or already saved) item MUST offer "Add to
  playlist". This replaces 003 FR-006a's "no buttons": the confirmation MUST still close by itself
  when not touched, still be announced to screen readers, and still return the user to the app they
  shared from. Failure messages MUST NOT offer it.
- **FR-021**: Tapping "Add to playlist" MUST keep the confirmation open while the user picks or
  creates a playlist, then add the item, confirm, and return the user to the app they shared from.
  The two-tap budget for saving (Constitution II) is unchanged: saving still needs no tap after
  choosing MeTime; adding to a playlist is an optional extra.
- **FR-022**: The confirmation MUST stay up long enough to reach the button: at least as long as
  today, longer with a screen reader, and it MUST NOT close while the user is interacting with it.
- **FR-023**: Adding from the confirmation MUST work offline and before the item's details have
  been looked up; saving MUST NOT wait for the playlist choice (Constitution II: the item is saved
  first).

**Order and removal**

- **FR-030**: Users MUST be able to reorder a playlist's items by dragging, and by screen-reader
  actions (move up, move down, move to top, move to bottom). The new order MUST be kept at once.
- **FR-031**: Users MUST be able to remove an item from a playlist, with Undo for a short time that
  puts it back in its place. Removing MUST NOT delete the item from the Library or other playlists.
- **FR-032**: Deleting an item from the Library (including a show, for its episodes) MUST remove it
  from every playlist; undoing that delete MUST put it back in the same playlists and places.

**Playing**

- **FR-040**: A playlist MUST offer Play, which starts where the user left off (the item they were
  on when it last stopped, or else the first unfinished item), and "Play from the beginning",
  which plays every item in order, finished ones included. Tapping an item MUST play the playlist
  from that item. When every item is finished, Play is replaced by "Play from the beginning".
- **FR-041**: Each item MUST open as it does from the Library: in MeTime's own player for its kind
  (YouTube videos in feature 004's player, podcast episodes in feature 005's audio or video
  player), or in its source's app when "Open items in their source app" is on and that app is
  installed (004 FR-055). An item opened in another app MUST make the playlist wait on it; when the
  user returns to MeTime, the playlist shows it with Next, and Next plays the next item.
- **FR-042**: When an item ends, the next unfinished item MUST start by itself (while "Play next
  automatically" is on, the default; off, playback stops and Play continues with that next item —
  setting added 2026-12-11), within 3 seconds on
  a typical connection; finished items (played to the end, or marked finished) are passed over and
  stay in the list, except under "Play from the beginning". Next skips finished items the same way;
  Previous goes to the item just before, finished or not. After the last item to play, playback
  MUST stop.
- **FR-043**: While a playlist plays, the player MUST show the playlist's name and position (for
  example "3 of 12") and offer Next and Previous. Previous within the first 5 seconds of an item
  goes to the item before; later it restarts the current item.
- **FR-044**: Items MUST resume from their saved place, and a finished item that is played (tapped,
  Previous, or "Play from the beginning") plays from its start (feature 004 and 005 rules); progress and engagement events MUST be recorded per item exactly as
  when played from the Library.
- **FR-045**: Items MeTime can't play in its own players (articles, blog posts, links, social
  posts, saved YouTube playlists) MUST open in MeTime's viewer for that item when the playlist reaches them, showing the
  playlist's position and Next and Previous, and the playlist MUST wait there until the user moves
  on. In the background or with the screen locked, the playlist MUST pause at such an item and open
  it when the user returns to MeTime.
- **FR-046**: An item that can't be played at the moment (offline, removed by its source, private,
  missing file) MUST be passed over with a brief message; playback MUST never stop silently or
  retry the same item endlessly.
- **FR-047**: Audio items MUST keep playing, and the next audio item MUST start, with the screen
  locked or MeTime in the background; the system's media controls and headphones MUST offer next
  and previous. YouTube videos MUST NOT play in the background (004 FR-022): when one is next while
  MeTime isn't in front, the playlist pauses at it until the user returns and plays.
- **FR-048**: Only one thing plays at a time. Starting something outside the playlist MUST stop the
  playlist at its current item; Play on the playlist MUST then continue from there (FR-040).
- **FR-049**: Reordering or removing items while a playlist plays MUST take effect on what plays
  next without interrupting the current item; removing the current item MUST go on to the next.

**Data and quality**

- **FR-050**: Playlists (names, order, items and episodes) MUST be included in the library export,
  kept by the device backup like the rest of the library (001 FR-027), and removed by "erase
  everything" (001).
- **FR-051**: Every new screen and control MUST meet MeTime's accessibility rules: screen-reader
  labels and actions, large text up to the largest size, contrast, dark mode, right-to-left
  layouts and tablets (Constitution, accessibility rules).
- **FR-052**: The ordering, adding, removing and what-plays-next rules MUST be defined once and
  shared by both platforms, with tests written first (Constitution V and IV). Android is delivered
  first; iOS MUST then match it before the feature is done.
- **FR-053**: Nothing in this feature sends data off the device; playlists hold no identifiers
  beyond the user's own items (Constitution III).

### Key Entities

- **Playlist**: a user-named, ordered list of Library items. Has a name (unique ignoring case), when
  it was created and last changed, and its entries in order. Belongs to the device's library;
  deleted with undo like items.
- **Playlist entry**: one Library item's, or one show episode's, place in one playlist. Each has at
  most one entry per playlist and may be in many playlists. Removed with undo; removed with its item when the item is
  deleted, and restored with it.
- **Playback session** (while playing a playlist): which playlist, which entry is playing, whether
  it's playing from the beginning (finished items included), and where to continue; kept so the user can continue after stopping or starting something else.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: A user can create a playlist and add an item to it from the Library in under 15
  seconds and no more than 4 taps (with the name typed).
- **SC-002**: Adding a just-shared item to an existing playlist from the confirmation takes no more
  than 2 taps after the confirmation appears, and returns the user to the app they shared from.
- **SC-003**: Ignoring the confirmation's button, saving is exactly as quick as before this
  feature: confirmation within 1 second, closing by itself (003 FR-006).
- **SC-004**: In a playlist of playable items (audio and video), every item after the first starts by itself within
  3 seconds of the previous one ending, on a typical connection, in 95% of transitions.
- **SC-005**: Playlists of 1,000 items open and scroll without visible stutter on a mid-range
  device, and reordering one item takes effect at once.
- **SC-006**: No item is ever removed from the Library by any playlist action (removing from a
  playlist, deleting a playlist), verified by tests on both platforms.
- **SC-007**: All playlist features work with the device offline (except playing items that need
  the network), verified by the no-network tests.
- **SC-008**: Every new control is reachable and usable with VoiceOver and TalkBack, including
  reordering, verified by accessibility audits on both platforms.

## Assumptions

- Modelled on YouTube playlists for what users expect (name, ordered items, play through, reorder,
  remove, delete), but local only: no sharing, privacy settings, collaborators or descriptions in
  this feature. Shuffle, repeat and saving someone else's playlist are left for later, as is
  playing a saved YouTube playlist's videos one by one.
- Playlists contain Library items and single show episodes or posts; items from outside MeTime are
  saved to the Library first (as the share flow does).
- The order of the Playlists tab is most recently changed first; there is no manual ordering of
  playlists in this feature.
- No default "Watch later" playlist: the Library itself plays that role.
- "Short time" for Undo matches the Library's (about 10 seconds on Android and 6 on iOS, longer
  with a screen reader).
- The playlist's picture is its first item's picture; no custom covers.
- One sharing shortcut per playlist in the share sheet (roadmap: "Share straight into a playlist")
  is not part of this feature; this feature provides what it needs.
- Delivery is Android first, then iOS (Clarifications); both are required (Constitution IV).
- The schema change adds playlists and entries; per the project's rules each release that changes
  the schema adds a fixture database for migration tests.
