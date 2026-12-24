# Feature Specification: Music albums from local folders

**Feature Branch**: `007-local-audio-albums`

**Created**: 2026-12-20

**Status**: Draft

**Input**: User description: "Add support for local files starting with audio. I want to be able to add
a music album as a folder and it shows up in library with album art, artist name, release date etc.
There's an sd card on this computer with music folders and files you can use for testing." Later:
"do not rely on folder or file names for naming albums or songs."

## Clarifications

### Session 2026-12-20

- Q: When the picked folder holds music from several albums, what happens? → A: Every album found
  in it, including in the folders inside it, is added as its own Library item, grouped by the
  files' album tags (FR-004, FR-006).
- Owner's rules: names come only from the files' tags, never from folder or file names (FR-010);
  music is never marked finished by listening, only by the user (FR-032).

## Context

Until now everything in the Library comes from the web: links, videos, articles and the podcasts
and blogs of feature 005. The constitution has always promised local folders (Platform & Data
Constraints, "Local folders"; Principle I: local content plays offline). This feature delivers
the first part: **music albums**. Someone picks a folder of music files on their phone (internal
storage, an SD card, a USB drive, or the iPhone Files app) and each album in it appears in the
Library as one item, with its cover, artist, release year, track count and length. Opening it
lists the tracks, which play in MeTime one after another, like a show's episodes (feature 005).

**Music is never finished by listening** (the owner's rule, 2026-12-20): unlike a podcast episode,
an album or track is only marked finished when the user says so. Listening to the end doesn't
finish it; people play albums again and again.

**Names come only from the music files' own tags** (the owner's rule, 2026-12-20): the album's
title, the artist and each track's title are read from the details stored inside the files, never
made up from folder or file names. Folder and file names are only ever used to find the files.

The files stay where they are: MeTime refers to them, never copies, moves, renames or deletes
them, and never uploads them or their names (Principle III). If the folder goes away, for example
because the SD card was taken out, the album says it can't be found until it's back.

Video files and other kinds of local content come later; this feature is audio only.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Add an album and see it in the Library (Priority: P1)

Someone has an album's music files in a folder on their phone or on a memory card. In MeTime they
choose "Add item", then "Add music from a folder", and pick the folder in the system's own folder
picker. A moment later the Library has one new item for the album: its cover art, its title, the
artist, the year it came out, how many tracks it has and how long it is in all. It's styled as a
collection, like a podcast, so it's clearly a whole album rather than a single song.

**Why this priority**: This is the core of the request: a folder of music becomes a complete,
good-looking album in the Library. Everything else builds on it.

**Independent Test**: Pick the folder of an album whose files carry full tags and embedded cover
art (for example "A Momentary Lapse of Reason" from the test card). The Library shows one item with
that cover, the title "A Momentary Lapse of Reason", "Pink Floyd", "1987", "10 tracks" and the total
length; nothing in it comes from the folder's or files' names.

**Acceptance Scenarios**:

1. **Given** the user is in the Library, **When** they choose "Add item" and then "Add music from a
   folder", **Then** the system's folder picker opens, and MeTime asks for no other storage or media
   permission.
2. **Given** the user picked a folder holding one album's files, **When** MeTime has read them,
   **Then** one album item appears at the top of the Library within 5 seconds for an album of up to
   30 tracks, with the cover, album title, artist, release year, track count and total length.
3. **Given** the files' tags name the album, the album's artist and each track, **When** the album
   is shown anywhere in MeTime, **Then** every name shown comes from those tags, even when the
   folder or file names say something different.
4. **Given** an album item, **When** a screen reader reaches it, **Then** it is announced as an
   album with its title, artist, year, track count and length, as one entry.
5. **Given** an album item, **When** the user uses the Library's filters (feature 002), **Then** it
   counts as Audio, its length is the whole album's, and its status is not started until something
   in it is played, then in progress, and finished only once the user marks it finished.
6. **Given** the album's folder was already added, **When** the user picks it again, **Then** no
   second item appears; MeTime says it's already in the Library and shows it.

---

### User Story 2 - Play an album (Priority: P1)

Tapping the album opens its screen: the cover, title, artist, release date, and the tracks in the
album's order, each with its number, title and length (and the track's artist when it differs
from the album's). The user plays the whole album or starts from any track. It plays in MeTime
with the same player as podcast episodes: in the background, from the lock screen with the album's
cover, and on to the next track when one ends. Coming back later, it carries on where they stopped.

**Why this priority**: Listening is the point of adding music; without it the album is only a
picture in a list.

**Independent Test**: Open the album, tap "Play", let track 1 end: track 2 starts by itself. Lock
the phone: the lock screen shows track 2's title, the artist and the album cover, and pauses it.
Reopen the album later: "Continue" resumes track 2 where it paused. Turn on airplane mode: it still
plays.

**Acceptance Scenarios**:

1. **Given** an album item, **When** the user taps it, **Then** the album's screen opens with its
   cover, title, artist, release date, total length and every playable track in order: by disc
   number, then track number.
2. **Given** the album's screen, **When** the user taps "Play" or a track, **Then** it starts
   playing in MeTime within 1 second, with play/pause, previous and next track, skip back 15
   seconds, skip forward 30 seconds, a scrubber, elapsed and remaining time and playback speed.
3. **Given** a track is playing, **When** it ends, **Then** the album's next track starts, unless
   the user turned "Play next automatically" off (feature 005), and after the last track playback
   stops.
4. **Given** a track is playing, **When** the user locks the phone or switches app, **Then**
   playback continues and the system's lock-screen controls show the track title, the artist, the
   album and its cover, and control playback, including next and previous track.
5. **Given** the user stopped part way through a track, **When** they come back to the album,
   **Then** "Continue" resumes that track a few seconds before where they stopped.
6. **Given** a track or the whole album played to its end, **When** the user looks at it, **Then**
   it is not marked finished: music is finished only when the user marks it so. A track played to
   its end starts from its beginning next time, and after the last track "Play" starts the album
   from track 1 again.
7. **Given** the phone is offline, **When** the user plays an album, **Then** it plays normally;
   nothing about local music needs a connection.
8. **Given** a track or the album, **When** the user chooses "Mark as finished" or "Mark as not
   finished", **Then** its state changes as for any item (feature 004).
9. **Given** an album, **When** the user adds it to a playlist (feature 006), **Then** the playlist
   plays its tracks in order where the album sits.

---

### User Story 3 - The album stays in step with its folder (Priority: P2)

Music folders change, and memory cards come and go. When tracks are added to the folder or removed
from it, the album follows. When the card is taken out or the folder deleted, the album stays in
the Library but says its music can't be found, and works again as soon as the card is back. If the
user wants it gone, they remove it from MeTime, which never touches the files.

**Why this priority**: The constitution requires that MeTime pick up added and removed files and
cope with folders going away; without it albums go stale or fail confusingly.

**Independent Test**: Add an album from the SD card. Copy a new track into its folder and open the
album: the track appears in its place. Take the card out: the album is marked "Can't find this
album's music" and its tracks don't play. Put the card back: it plays again with its progress
intact. Remove the album from MeTime: the files are all still on the card.

**Acceptance Scenarios**:

1. **Given** files were added to or removed from an album's folder, **When** the user opens the
   album or returns to MeTime, **Then** within 10 seconds the album's tracks, count and length match
   the folder, and the progress of the tracks still there is kept.
2. **Given** the album's folder can't be reached (card removed, folder deleted or renamed, access
   withdrawn), **When** the user looks at the album, **Then** it says "Can't find this album's
   music" and why it may be, its tracks can't be played, and its cover, details and progress stay.
3. **Given** an album whose folder was unreachable, **When** the folder can be reached again,
   **Then** the album works again on its own, with its progress.
4. **Given** the system no longer lets MeTime read the folder, **When** the user opens the album,
   **Then** MeTime offers to pick the folder again to restore access.
5. **Given** an album item, **When** the user deletes it from the Library, **Then** MeTime asks to
   confirm, says the music files stay where they are, and removes only the album from MeTime (with
   Undo, as for any item); no file is changed.
6. **Given** a track is playing, **When** its file disappears, **Then** playback stops with a
   message and the next track that can be found plays (or nothing, if none can).

---

### User Story 4 - Folders that aren't perfectly tagged (Priority: P3)

Real music collections are messy: some files have no cover, some are missing tags, some are in
formats the phone can't play. MeTime still adds what it can, shows honest placeholders instead of
inventing names, and says what it skipped.

**Why this priority**: The test card alone has albums without cover art, tracks without numbers and
Windows Media files; the feature must handle them gracefully, but the well-tagged album comes first.

**Independent Test**: Add "Best Of" by Umm Kulthum (no cover, no track numbers) and "Black Ice" by
AC/DC (Windows Media files). The first shows a placeholder cover and its tracks in a stable order;
the second, on a phone that can't play Windows Media, is not added and MeTime says no file in the
folder can be played here.

**Acceptance Scenarios**:

1. **Given** no file in the album has embedded cover art, **When** the folder holds a picture (for
   example a front cover image), **Then** that picture is the album's cover; otherwise the album
   gets MeTime's placeholder cover, coloured from the album's tags.
2. **Given** a file has no title tag, **When** its track is listed, **Then** it is called "Track"
   and its number (or "Untitled track" without one), never its file name.
3. **Given** the files have no album tag or no artist tag, **When** the album is shown, **Then** it
   is called "Unknown album" or "Unknown artist", never the folder's name.
4. **Given** some tracks have no track number, **When** the album is listed, **Then** they come
   after the numbered ones, in a stable order that doesn't change between visits.
5. **Given** some files are in a format this phone can't play, **When** the album is added,
   **Then** the playable tracks are added and the album's screen says how many files were skipped
   and why; when no file can be played, nothing is added and MeTime says so.
6. **Given** a file is damaged or its tags can't be read, **When** the folder is read, **Then** that
   file is skipped and counted with the others; one bad file never stops the album being added.

---

### Edge Cases

- **A folder holding several albums** (an artist's folder, or a whole memory card): every album found
  in it, including in folders inside it, becomes its own Library item, grouped by the files' album
  tags (FR-004).
- **One album split across folders** (for example "Disc 1" and "Disc 2" folders with the same album
  and album-artist tags): when both are added they become one album, its tracks ordered by disc.
- **Tracks by several artists** (a compilation): the album's artist is the album-artist tag;
  without one and with differing track artists it is "Various artists"; each track shows its own
  artist.
- **The same file reached twice** (picked again inside another folder already added): it is listed
  once.
- **Very large folders** (a whole card, about 900 files on the test card): reading happens in the
  background and the Library stays usable; albums appear as they're read.
- **Dates in different forms** ("1987", "2005-01-25T00:00:00Z"): the Library shows the year; the
  album's screen shows the full date when the tags have one.
- **Very long or unusual text in tags** (very long titles, right-to-left scripts such as Arabic):
  shown in full where there's room and cut short with an ellipsis elsewhere, in the right direction.
- **Huge embedded pictures** in tags: the cover is shrunk for MeTime's use; a picture too large to
  read safely is ignored.
- **A card that's slow to read**: the album appears with a "reading" state rather than blocking.
- **Erase everything** (feature 001): removes the albums from MeTime and never touches the files.
- **Export** (feature 001): albums and tracks are exported with their details, progress and notes,
  and a reference to the folder, never the files.

## Requirements *(mandatory)*

### Functional Requirements

**Adding**

- **FR-001**: "Add item" MUST offer "Add music from a folder", which opens the platform's own
  folder picker. MeTime MUST read only folders the user picks, keep access to them across restarts
  through the platform's scoped mechanism, and MUST NOT ask for broad storage or media-library
  permissions (Constitution X).
- **FR-002**: MeTime MUST read the picked folder in the background without blocking the app, and
  MUST add an album item as soon as an album's files have been read.
- **FR-003**: A file MUST be part of an album when it is an audio file this phone can play; at
  least MP3 and AAC/M4A files MUST be supported on both platforms. Other files MUST be ignored.
- **FR-004**: Tracks MUST be grouped into albums by their album and album-artist tags (or the track
  artist when there's no album-artist tag), never by folder.
- **FR-005**: Adding a folder, or files, already in the Library MUST NOT create a duplicate; MeTime
  MUST say it's already there and show the album.
- **FR-006**: A picked folder MUST be read with every folder inside it, and every album found MUST
  become its own Library item. While a large folder is read, MeTime MUST show that it's reading and
  how many albums it has added so far, and MUST let the user keep using the app.

**Details and naming**

- **FR-010**: The album's title, its artist and every track's title and artist MUST come only from
  the tags embedded in the music files. Folder names and file names MUST NOT be shown as, or used
  to make, any name.
- **FR-011**: Where a name is missing from the tags, MeTime MUST show a plain placeholder: "Unknown
  album", "Unknown artist", "Various artists" (several track artists and no album artist), "Track
  N" (a track number without a title) or "Untitled track".
- **FR-012**: The album's release date MUST come from the files' date or year tags; the Library
  MUST show the year, and the album's screen the full date when the tags hold one. With no date,
  none is shown.
- **FR-013**: Each track's length MUST come from the audio itself; the album's length MUST be the
  sum of its playable tracks' lengths.
- **FR-014**: The album's cover MUST be the front-cover picture embedded in its tracks (the first
  track that has one), else a picture file in the album's folder, else MeTime's placeholder cover.
  MeTime MUST keep a reduced copy of the cover so the album still shows it when its folder can't be
  reached.
- **FR-014a**: When an album has no cover from its files, or only a small one, MeTime MAY look one up
  online, sending only the album's and artist's names from its tags, to public sources whose terms
  allow it in a paid app without a separate agreement, or that have confirmed so in writing
  (constitution 2.6.0 III, "Album covers for local music"; research R14; the Cover Art Archive's
  confirmation is a release blocker). Each album is looked up once; a setting, on by default, turns it off.
- **FR-014b**: When no cover is found either in the files or online, MeTime MAY show the artist's photo
  instead (constitution 2.7.0 III; research R15), under FR-014a's setting and limits, with the
  photo's author and licence on the album's screen. The artist is found by name; when the name
  matches no artist or several, by the album's title and up to three of its songs. When that doesn't
  settle it, the placeholder stays: never a doubtful person's photo. The
  photo is shown whole on the card, and cropped from its top where the picture is square, so the face
  isn't cut. A cover found later, in the
  files or online, replaces the photo.
- **FR-015**: Tracks MUST be ordered by disc number, then track number; tracks without a number
  MUST follow, in a stable order.
- **FR-016**: MeTime MUST read only the tags it needs (title, artist, album, album artist, track and
  disc numbers, date, genre, cover picture). Any other tag, including purchase details, account
  names or email addresses, comments and private or vendor-specific data, MUST NOT be read into,
  kept in or exported from the library, and MUST NOT be logged (Constitution III, X).
- **FR-017**: Text read from tags MUST be treated as untrusted: kept to a sensible length, with
  control characters removed, and never interpreted as markup or a link (Constitution X).

**The Library and the album's screen**

- **FR-020**: An album MUST appear in the Library as one item styled as a collection, showing its
  cover, title, artist, year, track count and total length, and announced as one entry by screen
  readers.
- **FR-020a**: The album's card MUST show a music icon when the album is music and an audio icon when it
  isn't, or when nothing tells: by its genre tag (spoken genres such as Speech, Audiobook or Quran are
  audio, any other music); without a telling genre, music when its cover was found in the music
  catalogue. Screen readers say which.
- **FR-021**: The Library's filters (feature 002) MUST treat an album as Audio, by its total length,
  as not started until any of it is played, then in progress, and finished only when the user
  marked it finished (FR-032).
- **FR-022**: The album's screen MUST show the cover, title, artist, release date, total length,
  "Play" (or "Continue"), the number of files skipped, if any, and every track with its number,
  title, length, artist when different from the album's, and state (not started, in progress with
  progress, or finished when the user marked it so).

**Playing**

- **FR-030**: Tracks MUST play in MeTime's own player (feature 005), offline, in the background and
  from the system's lock-screen and media controls, which MUST show the track, artist, album and
  cover and offer next and previous track. Previous within a track's first 5 seconds plays the track
  before; later, or on the first track, it starts the track again. There is no next on the last track.
- **FR-031**: When a track ends, the album's next playable track MUST start, following the "Play
  next automatically" setting (feature 005); after the last track, playback stops.
- **FR-032**: Each track's position MUST be kept. Listening MUST NEVER mark a track or an album
  finished, whether to the end of a track or of the whole album (the owner's rule): only "Mark as
  finished" does, on a track or the album, and "Mark as not finished" undoes it. Marking the album
  finished marks none of its tracks, and finishing every track by hand doesn't finish the album.
  A track played to its end goes back to its beginning.
- **FR-033**: "Continue" MUST resume the track last played, a few seconds before where it stopped;
  once the album's last track has played to its end, the album offers "Play" from track 1.
- **FR-034**: Listening MUST be recorded as for episodes (opened and time spent; "finished" only
  when the user marks it), for Insights, on the device only.
- **FR-035**: An album MUST be addable to a playlist, where it plays its tracks in order.

**Keeping in step**

- **FR-040**: MeTime MUST check an album's folder for added, removed and changed files when the
  album is opened and when MeTime returns to the foreground (at most once every few minutes per
  folder), in the background, and update the album to match, keeping the progress of tracks that
  remain.
- **FR-041**: When an album's folder can't be reached, the album MUST stay in the Library marked
  "Can't find this album's music", with its details, cover and progress; its tracks MUST NOT be
  playable; and it MUST work again on its own once the folder can be reached.
- **FR-042**: When the system no longer grants access to a folder, MeTime MUST offer to pick the
  folder again, and restore the album when the same folder is picked.
- **FR-043**: Deleting an album from the Library MUST be confirmed, say that the files stay where
  they are, offer Undo, and never change any file. MeTime MUST NEVER copy, move, rename, change or
  delete the user's music files.
- **FR-044**: Files that can't be played on this phone, or can't be read, MUST be skipped and
  counted, and the album's screen MUST say how many and why; if no file in a folder can be played,
  nothing is added and MeTime says so.

**Privacy and data**

- **FR-050**: Music files, their names and their paths MUST NOT leave the device: not to any
  service, not in crash reports or diagnostics, and not in logs (Constitution III, X).
- **FR-051**: Export MUST include albums and tracks with their details, state, progress and notes,
  and a description of where the folder was, never the files or the cover pictures.
- **FR-052**: The library change that adds albums and tracks MUST be a versioned, non-lossy
  migration with a fixture, as for every schema change (Constitution V; CLAUDE.md).

**Both platforms**

- **FR-060**: Everything in this feature MUST work the same on iOS/iPadOS and Android
  (Constitution IV). Which formats play may differ by platform; each platform MUST say so clearly
  for the files it can't play.

### Key Entities

- **Music folder**: a folder the user picked, with the platform's lasting permission to read it,
  whether it can be reached now, and when it was last read. Holds one or more albums.
- **Album**: a Library item. Title, artist, release date, cover (a kept reduced copy), genre, total
  length, track count, skipped-file count, its folder(s), state and progress; finished only when
  the user marks it.
- **Track**: one playable file of an album. Title, artist, disc and track numbers, length, its file
  (by the platform's reference, never shown), position, state, and when it was last played.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: Someone can add an album from a folder and see it complete in the Library (cover,
  title, artist, year, tracks, length) in under 30 seconds from tapping "Add item", for an album of
  up to 30 tracks.
- **SC-002**: On the test card, 100% of albums whose files carry album and artist tags show the
  same title and artist as the tags, and no name shown anywhere in MeTime matches a folder or file
  name that differs from the tags.
- **SC-003**: Albums whose files embed a cover show that cover in 100% of cases on the test card.
- **SC-004**: Playback starts within 1 second of tapping a track, and the next track follows with
  no more than 1 second of silence.
- **SC-005**: Adding a folder of about 900 files (the whole test card) never makes the app
  unresponsive, and every playable album appears within 2 minutes on a mid-range phone.
- **SC-006**: Taking the card out and putting it back loses no progress, and no album needs to be
  added again.
- **SC-007**: With every collection setting off and the phone online, adding and playing albums
  sends nothing from the device (checked by the existing no-network tests).
- **SC-008**: Nothing in the library, its export or the app's logs contains a tag MeTime doesn't
  need, such as a purchase account name or email address found in the files.
- **SC-009**: Playing every track of an album to its end leaves the album and its tracks not
  finished in 100% of cases; only the user's "Mark as finished" finishes them.

## Assumptions

- **Audio only, music first.** Video files and other local content are later features. Audiobooks
  and podcasts saved as files are treated as albums if they're tagged as albums.
- **Formats.** MP3 and AAC/M4A play on both platforms; others (FLAC, Ogg, Opus, WAV, Windows Media)
  are added where the platform can play them and skipped with a note where it can't. On the test
  card the 15 Windows Media files are expected to be skipped on iPhone.
- **Placement of cover pictures in folders.** When several pictures sit in a folder, the one whose
  name says it's the front cover is preferred; this uses names only to choose a picture, never as a
  name.
- **Order of untagged tracks.** Tracks without numbers are ordered after the numbered ones in the
  folder's own listing order; that order is never shown as a name.
- **Finished, for music.** Feature 005's rule (an episode played to its end is finished) doesn't
  apply to music. The "Played" history and time spent still count for Insights.
- **Same player as feature 005.** Albums reuse the episode player, mini player, lock-screen
  controls, "Play next automatically" and listening records; this feature adds next and previous
  track for albums.
- **Delivery order.** Both platforms in this feature; the rules (grouping, naming, ordering,
  states) live in the shared core with shared tests, and each app only reads tags and plays files.
- **Testing.** The owner's memory card (about 30 artists, 840 MP3, 44 M4A and 15 Windows Media
  files) is used for manual checks on a computer and on the phone; automated tests use small
  generated files with known tags, never the owner's music, and none of its names or details are
  committed.
- **No editing of tags** and no lyrics or online lookups of album details in this feature: names
  come only from the files; covers from the files, a cover picture in the folder, or as FR-014a and
  FR-014b allow.
