# Feature Specification: Library screen, first iteration

**Feature Branch**: `002-library-screen`

**Created**: 2026-11-29

**Status**: Draft

**Input**: User description: "Library screen first iteration. Basic layout and showing items that are saved in the library."

## Clarifications

### Session 2026-11-29

- Q: What should tapping an item do in this first iteration? → A: Nothing; opening items is a
  later feature. Tapping an unavailable item still explains why it's unavailable.
- Q: Can the user remove items in this iteration? → A: No, removing items is a later iteration.
- Q: How is "where it came from" shown? → A: As an icon for the source, with a generic icon for
  the item's kind when the source has none.
- Q: What may the Library send off the device? → A: Only feature 001's Sentry crash reports and
  diagnostics (while on) and, later, opt-in experiments; no personal data or library contents.
  Pictures may be fetched from their own addresses.
- Q: On phones, how should each saved item be laid out? → A: Artwork-forward cards: a large
  picture on top, title and details below, each card tinted with colours taken from its picture.
- Q: Should pictures be kept on the device after they're shown? → A: Yes, in a picture cache of
  about 100 MB, least recently used removed first; counted in Storage, cleared by Erase, never
  backed up.
- Q: What should the Library experience be modelled on? → A: Popular apps with similar
  multimedia feed experiences (see Design references): familiar card anatomy and behaviour, in
  MeTime's own visual identity.
- Q: Should each card show when the item was saved? → A: Yes, relative ("Saved 2 days ago"),
  switching to a short date after a week, as feed apps do.
- Q: What does an article show where a video shows its length? → A: An estimated reading time
  ("6 min read") when the article's details include its length in words; otherwise nothing.
- Q: Which sources get their own icon? → A: YouTube, TikTok, Instagram, Facebook, X, Threads,
  Spotify, podcasts, RSS, websites and the user's own files; every other source gets a generic
  icon for the item's kind. Icons are MeTime's own simple glyphs unless a brand's guidelines
  allow its logo.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - See everything I've saved, newest first (Priority: P1)

The user opens MeTime's Library and sees every item in their library: videos, podcast episodes,
articles, links and files from their own folders, with the most recently saved at the top. Each
item shows enough to recognise it at a glance: its picture, its title, where it came from, what
kind of thing it is, how long it is, and whether they've started or finished it.

**Why this priority**: The Library is the app's home screen and the reason to save anything.
Until it shows what's saved, the library can't be used at all.

**Independent Test**: Load a library with items of every kind (the debug sample library has
10,000), open the Library, and check that every item appears once, newest first, with its details.

**Acceptance Scenarios**:

1. **Given** a library with saved items, **When** the user opens the Library, **Then** every item
   is listed once, ordered by when it was saved, newest first.
2. **Given** an item with a picture, title, source, kind and length, **When** it appears in the
   list, **Then** all five are shown; an item without a picture shows a placeholder for its kind,
   and an item without a known length shows none.
3. **Given** an item the user has started or finished, **When** it appears, **Then** the list
   shows how far they got (in progress) or that it's finished.
4. **Given** an item that is no longer available (for example a file removed from the user's
   folder), **When** it appears, **Then** it's shown as unavailable, still listed and readable.
5. **Given** an item with notes, **When** it appears, **Then** the list shows that it has notes.
6. **Given** an empty library, **When** the user opens the Library, **Then** they see the existing
   designed empty state (feature 001), not an empty list.
7. **Given** an unavailable item, **When** the user taps it, **Then** the app explains in plain
   language why it's unavailable rather than failing silently (Constitution XI).

---

### User Story 2 - Move through a large library smoothly (Priority: P1)

A user with thousands of saved items scrolls through the Library from top to bottom without
waiting, stuttering or losing their place.

**Why this priority**: Saving is effortless, so libraries grow large. A slow Library makes the
whole app feel broken.

**Independent Test**: With the 10,000-item sample library, open the Library, scroll from the top
to the bottom and back, leave for another area and return.

**Acceptance Scenarios**:

1. **Given** a 10,000-item library, **When** the user opens the Library, **Then** the first items
   appear quickly (SC-001) and scrolling stays smooth all the way down.
2. **Given** the user has scrolled down, **When** they switch to another area and come back
   within the same session, **Then** the Library is where they left it.
3. **Given** the library changes while the Library is open (for example an item is added),
   **When** the change is saved, **Then** the list updates without the user leaving the screen and
   without jumping away from what they're looking at.

---

### Opening items: a later feature

Opening an item (in its source app, the browser, a file, or a MeTime item page) is a later
feature. In this iteration, tapping an available item does nothing (FR-013); tapping an
unavailable item explains why it's unavailable (FR-014, User Story 1 scenario 7).

---

### User Story 3 - Looks great and works for everyone (Priority: P1)

The Library follows the visual identity set in feature 001 (bold, content-coloured, native to
each platform) and works with the largest text size, screen readers, right-to-left languages,
light and dark mode, and on phones and tablets.

**Why this priority**: The Library is the screen people see most; the design and accessibility
promises of feature 001 (FR-012 to FR-015d, SC-004, SC-009) have to hold here first.

**Independent Test**: Walk the Library with each accessibility setting on both platforms, on a
phone and a tablet, and run the accessibility audits and screenshot tests.

**Acceptance Scenarios**:

1. **Given** any text size up to the largest, **When** the Library is shown, **Then** every
   item's title and details are readable and nothing important is cut off.
2. **Given** a screen reader, **When** the user moves through the list, **Then** each item is read
   as one entry with its title, kind, source, length, progress and when it was saved, in that
   order.
3. **Given** a tablet, **When** the Library is shown, **Then** the cards are laid out in several
   columns instead of stretching one column.
4. **Given** pictures with any colours, **When** they appear, **Then** all text stays readable
   (the content-colour engine's contrast guarantee, feature 001 FR-015b).

---

### Edge Cases

- Very long titles wrap to a limited number of lines and end with an ellipsis; the full title is
  available to screen readers.
- Titles in right-to-left scripts, or mixing scripts, display in their own direction.
- An item whose picture can't be loaded (offline and not cached, removed, slow) shows the kind's
  placeholder; the list never waits for pictures and never shows a broken-image icon.
- Offline, pictures already in the cache still show; when the cache is full, the least recently
  shown pictures are dropped and fetched again the next time they're needed.
- Items whose details are still being looked up (just saved) show what's known (at least the
  title, which falls back to the link or file name) and fill in when the details arrive.
- An item of a kind this version doesn't know (saved by a newer version) still appears, with a
  generic placeholder (feature 001: newer values survive).
- Two items saved at the same moment keep a stable order between visits.
- Items with a progress greater than their length, or a negative length, from a damaged or
  repaired library are shown sensibly (progress capped at 100%) and never crash the screen.
- The library can't be read while the Library is open (for example a storage error): the screen
  says so plainly and offers to try again, without losing what it already shows (Constitution XI).

## Requirements *(mandatory)*

### Functional Requirements

**Listing**

- **FR-001**: The Library MUST list every item in the user's library, each exactly once.
- **FR-002**: Items MUST be ordered by when they were saved, newest first. Items saved at the same
  moment MUST keep a stable order.
- **FR-003**: When the library is empty, the Library MUST show the empty state from feature 001
  (FR-005 there), not an empty list.
- **FR-004**: The list MUST update while it's open when items are added, changed or removed,
  without moving the user away from the items they're looking at.

**What each item shows**

- **FR-005**: Each item MUST show its picture (or a placeholder chosen by its kind), its title,
  where it came from as an icon (for example YouTube, a podcast app, a website or "Your files"),
  its kind, its length when known (for articles, an estimated reading time such as "6 min read"
  when the word count is known), and when it was saved: relative ("Saved just now", "2 h ago",
  "2 days ago"), switching to a short date ("Saved 12 Nov") after a week. Following the feed apps
  in Design references, the length sits as a badge on the picture's corner, progress is a thin bar
  along the picture's bottom edge, and the source icon sits beside the title with a one-line
  details row below it (for example "Podcast · Saved 2 days ago"). Videos, podcast episodes and media files that are available show a play button over the middle of the picture (in place of the kind's glyph when there's no picture); it's a visual cue only until opening items arrives (FR-013). A source with no icon of its own shows a generic icon for
  the item's kind (video, podcast, web link). Every source icon MUST have a text name for screen
  readers.
- **FR-006**: Each item MUST show its progress: nothing for unplayed, how far along for in
  progress, and a clear finished mark for finished.
- **FR-007**: Each item MUST show when it has one or more notes.
- **FR-008**: Unavailable items MUST stay listed and be shown as unavailable (Constitution XI),
  with the reason available on tap.
- **FR-009**: Pictures MUST never delay the list: items appear immediately with a placeholder,
  and the picture fills in when ready. Pictures MUST be fetched only for items on or near the
  screen.
- **FR-009a**: Pictures, once fetched, MUST be kept in a picture cache of about 100 MB so the
  Library shows them offline and doesn't fetch them again. When the cache is full, the least
  recently shown pictures are removed first. The cache MUST live in MeTime's cache storage: it's
  counted in Settings → Storage, cleared by Erase all data, and never included in backups or phone
  transfer (feature 001 FR-028, invariant 19).
- **FR-010**: Each item is a card: its picture large at the top, its title and details below,
  and the card tinted with colours taken from its picture (or from the kind's placeholder when
  there's no picture). Card colours MUST keep text readable (feature 001 FR-015b) and MUST be
  worked out once per picture and remembered, so scrolling never waits for them.

**Performance and position**

- **FR-011**: The Library MUST stay smooth while scrolling a 10,000-item library on the reference
  devices (feature 001 plan).
- **FR-012**: The scroll position MUST be kept when the user switches to another area and back
  within the same session.

**Opening items**

- **FR-013**: Tapping an available item does nothing in this iteration; opening items is a later
  feature.
- **FR-014**: Tapping an unavailable item MUST explain in plain language why it's unavailable.

**Filters** (added 2026-12-18)

- **FR-020**: The Library MUST offer filters above the cards, in three groups:
  - **Status**: Not started, In progress, Finished. A podcast or blog counts as in progress once any
    of its episodes or posts is started, and finished when all of them are.
  - **Type**: Video (videos, video playlists), Audio (episodes, podcasts), Article (articles, blogs
    and saved web pages, including posts whose lookup couldn't tell what they are). A file from the
    user's folders is found under both Video and Audio. An item of unknown kind, and a show not yet
    read, is found under none.
  - **Length**: under 10 min, 10 to under 30, 30 to under 60, 60 or more. The length is the one the
    card shows: for articles, the reading time. Items whose length isn't known, and shows
    (which have none), are listed after all the others, still narrowed by the other groups. Each of
    their cards says "Length unknown" while the Library is filtered by length.

  Several choices in one group widen it; groups narrow each other. Items stay newest first (with a
  length chosen, newest first among the known lengths, then among the unknown ones). Choosing
  a filter starts from the top of the list. Filters stay on while the app runs, across areas, and a
  new start shows everything. When nothing matches, the Library says so and offers to clear the
  filters; it doesn't show the empty-library screen.

**Design and accessibility**

- **FR-015**: The Library MUST follow feature 001's visual identity and platform conventions
  (FR-012 to FR-015d there): light and dark, content colour, designed motion that respects reduced
  motion.
- **FR-016**: On phones the cards are in one column. On tablets and wide windows the Library MUST
  use the width by showing the same cards in more columns.
- **FR-017**: Each item MUST be one screen-reader element announcing title, kind, source, length,
  progress and when it was saved; text MUST support the largest text size and right-to-left
  layout.

**Privacy**

- **FR-018**: Showing the Library MUST NOT send anything about the user's items off the device,
  except crash reports and usage diagnostics through Sentry while those settings are on (feature
  001, Constitution III v2.0), and, once that feature exists, opt-in experiment data. None of it
  may contain personal data or library contents (titles, links, notes, file names). Pictures from
  the web MAY be fetched from their own addresses (the item's thumbnail address) with no
  identifiers added, as needed for app functionality (Constitution III v2.1).
- **FR-019**: Items from the user's own folders MUST show their saved title, never their file
  location (Constitution III).

**Out of scope for this iteration**: opening items, searching, sorting other than newest first,
grouping, selecting several items, removing items, editing titles, adding items to
playlists, writing notes, playback, and the capture (share sheet) flow itself.

### Key Entities *(include if feature involves data)*

- **Saved item**: something in the library (video, podcast episode, article, link, or a file from
  the user's folder). Shown with its title, picture, source, kind, length, progress state, saved
  time and availability. Defined in feature 001's data model; this feature only reads it.
- **Note**: text the user wrote about an item. The Library only shows whether an item has notes.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: With a 10,000-item library on the reference devices, the first screen of items is
  shown within 1 second of opening the Library.
- **SC-002**: Scrolling the full 10,000-item list top to bottom shows no visible stutter (no more
  than 1% of frames dropped on the reference devices).
- **SC-003**: In usability testing, 90% of test users can tell, for 5 items they're shown, what
  kind of thing each is, where it came from and whether they've started it, within 5 seconds per
  item.
- **SC-004**: The Library passes the accessibility audits on both platforms (feature 001 SC-004)
  in light and dark, at the largest text size and in right-to-left layout.
- **SC-005**: With both privacy settings off and a library whose items have no pictures, opening
  and scrolling the Library sends no data off the device; with pictures, only requests to the
  pictures' own addresses are made.
- **SC-006**: In the design review against the reference apps (feature 001 SC-009 and this
  feature's Design references), the Library is judged familiar to users of those feed apps,
  native to each platform and visually distinctive.

### Design references

The Library is modelled on popular apps with multimedia feed experiences, so it feels familiar
from the first scroll. They are references for layout and behaviour only; MeTime keeps its own
look (feature 001 visual identity), names, icons and colours, and copies no other app's branding.

- **YouTube (home and Watch later)**: the card anatomy: a large 16:9 picture, length badge on the
  corner, a thin progress bar along the bottom edge for started items, source icon beside the
  title, a one-line details row with a relative time.
- **Apple Podcasts and Pocket Casts (library and up next)**: artwork-led cards for audio,
  clear finished and in-progress states, generous artwork on tablets.
- **Pocket (saved articles)**: how articles and links look among videos: a picture or a clean
  kind placeholder, the site as the source, reading-friendly titles.
- **Apple TV and Netflix ("Continue watching")**: progress on the picture itself, readable over any
  artwork.

These apps also set expectations the Library meets: pictures fill in without blocking scrolling,
the feed keeps its position, and nothing jumps while the user is reading. SC-006's design review
compares the Library against them as well as feature 001's references.

## Assumptions

- Items come from the existing library. The capture flow that adds items (the share sheet) is a
  separate, later feature; until then, items come from the debug sample library, a restored
  backup, or a later feature. The Library must work for libraries of any size up to at least
  10,000 items.
- Pictures are the item's thumbnail address when it has one. Fetching details for items that
  don't have them yet ("enrichment") belongs to the capture feature; the Library shows what's known.
- Where an item came from is shown with an icon for its source. Sources with their own icon:
  YouTube, TikTok, Instagram, Facebook, X, Threads, Spotify, podcasts, RSS, websites and the user's
  own files ("Your files"). Any other source shows a generic icon for the item's kind (video,
  podcast, web link). Source icons are MeTime's own simple glyphs, not copies of other companies'
  logos, unless their brand guidelines allow it. (2026-12-10: YouTube, TikTok, Instagram,
  Facebook, X, Threads, Spotify and RSS now show the brand's own logo in its own colours, from
  each brand's official logo pack; see `design/brands/README.md`.)
- Reading time is estimated from the article's word count when its details include it (about
  200–250 words a minute, rounded to whole minutes). Getting article details is the capture
  feature's job; until then most articles show no reading time.
- Instagram, X and Threads are added to the known sources (feature 001's data model lists
  `youtube`, `tiktok`, `facebook`, `spotify`, `podcast`, `rss`, `web`, `local_folder`, `unknown`);
  stored source values are free text, so no schema change is needed.
- Item colour from pictures uses the content-colour engine from feature 001.
- Reference devices, performance budgets and the design references are those of feature 001.
- Remembering the scroll position across app restarts is not required in this iteration; the
  24-hour area rule from feature 001 still applies.
