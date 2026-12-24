# Research: Music albums from local folders

Each decision follows the platform's current official guidance (checked 2026-12-20; the owner's rule
for outside services). Sources are listed with each decision.

## R1 Where albums and tracks live

- **Decision**: An album is a `content_item` of the new kind `album` (source `your_files`), so the
  Library, filters, notes, deletion with Undo, playlists (by `item_id`) and export treat it like any
  item. Its details go in a new `music_album` table keyed by the item, its tracks in `music_track`
  (never `content_item` rows, so no Library query can list a track, as feature 005's R1), and picked
  folders in `music_folder`. `engagement_event` gains a nullable `track_id`. Schema 5 → 6, additive.
- **Rationale**: Mirrors feature 005's show and episode split, which already works for the Library,
  counts and paging. Additive tables and one nullable column are the safest migration.
- **Alternatives**: storing tracks as `feed_episode` rows (reuses the player wiring, but
  `feed_episode.show_id` references `feed_show` and `media_url` is https-only; mixing them muddles
  every rule); one `content_item` per track (floods the Library, breaks "one album, one item").

## R2 Grouping, naming and ordering (shared core, pure)

- **Decision**: `AlbumGrouping` takes the facts read from files and returns albums:
  - **Key**: the album tag and the album-artist tag (else the track artist), compared after Unicode
    NFC, trimming, collapsing spaces and case folding. Files with no album tag are grouped per folder
    they sit in (keyed by the folder's opaque reference, never its name) as "Unknown album", so a
    card full of untagged files doesn't become one giant album.
  - **Across folders**: the same key in two picked folders, or two folders inside one, is one album
    (Disc 1 and Disc 2 folders).
  - **Album artist**: the album-artist tag; else the one track artist all tracks share; else
    "Various artists"; else "Unknown artist".
  - **Names**: only from tags (FR-010). Placeholders: "Unknown album", "Unknown artist", "Various
    artists", "Track N", "Untitled track". The placeholders are app strings, localised; the core
    returns which one applies, not text.
  - **Order**: disc number (missing = 1), then track number; tracks without a number follow, ordered
    by their relative path in the folder (used only to sort, never shown) and then their opaque
    reference, so the order is stable.
  - **Release date**: the earliest date found among the tracks, kept with its precision (year,
    month or day); ID3 `TDRC`/`TYER`/`TDRL`, iTunes `©day`.
  - **Genre**: the most common genre tag, ID3v1 numeric forms ("(17)", "17") mapped to names.
- **Rationale**: Grouping by tags is what the owner asked for (option A plus "never from names").
  Keeping it pure makes it fully testable first (Constitution V).
- **Alternatives**: grouping by folder (violates the naming rule when folders and tags disagree);
  MusicBrainz lookups (network, out of scope).

## R3 Scanning: who does what

- **Decision**: The core plans and merges; the apps only walk folders and read tags.
  1. The app walks the picked folder on a background thread and sends the core a listing of audio
     files: opaque reference, relative path (for ordering only), size, last-modified.
  2. The core answers which files are new or changed (by reference + size + last-modified).
  3. The app reads tags for those, in batches of up to 25 files, and hands each batch to the core.
  4. The core merges each batch in one transaction (`AlbumMerge`), so albums appear as they're
     read, and at the end removes tracks whose files have gone (keeping events, as R7).
  Scans run when a folder is added, when an album is opened, and when MeTime returns to the
  foreground (at most once every 5 minutes per folder; none in the background). One scan per folder
  at a time; a new request while one runs is folded into it.
- **Rationale**: Re-reading tags only for changed files keeps rescans of a 900-file card to a
  listing pass (seconds). Batches keep each transaction short so the Library stays responsive.
- **Alternatives**: change notifications (none for SAF trees; `NSFilePresenter` only sees
  coordinated writes and must be removed in the background on iOS, so neither sees an SD card
  being edited on a computer).

## R4 Folder access

- **Android** ([documents-files](https://developer.android.com/training/data-storage/shared/documents-files),
  [OpenDocumentTree](https://developer.android.com/reference/androidx/activity/result/contract/ActivityResultContracts.OpenDocumentTree)):
  `ActivityResultContracts.OpenDocumentTree`, then `takePersistableUriPermission` with read only.
  The tree URI (which carries the card's volume id) is the folder's reference. One grant per folder;
  the grant is released when the last album from that folder is deleted for good (after Undo
  expires) or the library is erased. Android 11+ doesn't let users pick the root of storage or of a
  "reliable" card, so the picker's hint says to choose the music folder.
  **State**: not in `getPersistedUriPermissions()` → *revoked* (offer to pick again); a query of
  the tree's root that throws `SecurityException` → revoked; `FileNotFoundException`,
  `IllegalArgumentException` or a null cursor → *unreachable* (card out, folder moved). Only those
  exceptions are caught (Constitution XI). Reinserting the same card makes it reachable again;
  a reformatted card has a new volume id, so its albums stay unreachable until picked again.
- **iOS** ([providing-access-to-directories](https://developer.apple.com/documentation/uikit/providing-access-to-directories),
  [fileImporter](https://developer.apple.com/documentation/swiftui/view/fileimporter(ispresented:allowedcontenttypes:oncompletion:))):
  SwiftUI `.fileImporter` with `[.folder]`; inside its completion, start the security scope, save
  `bookmarkData(options: .minimalBookmark)` (`.withSecurityScope` is macOS only) and stop the scope.
  On use: resolve the bookmark; when `isStale`, start the scope and save a fresh bookmark.
  **State**: resolving fails with a no-such-file or volume error, or `checkResourceIsReachable()` is
  false → *unreachable*; resolving works but `startAccessingSecurityScopedResource()` returns false,
  or reads fail with a permission error → *revoked*. Every successful start is paired with a stop
  (`SecurityScope` helper owns the pairing). Bookmarks to FAT cards whose volume serial is 0 can fail
  after replugging ([forum thread 773373](https://developer.apple.com/forums/thread/773373)): that
  shows as revoked, with "Choose the folder again", which restores the albums (FR-042).
- **Rationale**: Both are the platforms' scoped mechanisms the constitution requires; no broad
  storage or media-library permission is requested.

## R5 Walking folders

- **Android**: `DocumentsContract.buildChildDocumentsUriUsingTree` + `ContentResolver.query` with the
  projection document id, MIME type, display name, last modified, size; an explicit stack, not
  recursion; on `Dispatchers.IO`. Not `DocumentFile`, which Google says has substantial overhead
  ([DocumentFile](https://developer.android.com/reference/androidx/documentfile/provider/DocumentFile)).
  Document ids are opaque. Audio is chosen by `audio/*` MIME type, with the extension as a fallback
  when the provider reports `application/octet-stream`.
- **iOS**: `FileManager.enumerator(at:includingPropertiesForKeys:options:errorHandler:)` with
  `.isRegularFileKey`, `.contentModificationDateKey`, `.fileSizeKey`, `.contentTypeKey`,
  `.ubiquitousItemDownloadingStatusKey`; options `.skipsHiddenFiles`, `.skipsPackageDescendants`;
  inside one coordinated read of the folder (`NSFileCoordinator`), the scope open throughout. iCloud
  files not yet downloaded are listed but their tags aren't read until played (no bulk download).
- Display names are used only to recognise audio by extension, to sort untagged tracks (R2) and to
  prefer a front-cover picture (R6); never shown, never stored except the relative path for order.

## R6 Tags and covers

- **Android**: Media3's `MetadataRetriever` (`androidx.media3.inspector`, new artifact
  `media3-inspector`; Google's recommended way to read metadata without a player,
  [retrieving-metadata](https://developer.android.com/media/media3/exoplayer/retrieving-metadata)),
  `retrieveTrackGroups()` + `retrieveDurationUs()`, then `MediaMetadata.Builder().populateFromMetadata`
  so only known fields are mapped (title, artist, album, album artist, track and disc numbers,
  recording/release year-month-day, genre, front-cover `artworkData`). Raw entries (`PrivFrame`,
  comments, URLs, unknown MP4 atoms) are never kept or logged. It's `@UnstableApi`: the opt-in is
  confined to one adapter class.
- **iOS**: `AVURLAsset` and the async `load(.metadata)`/`loadMetadata(for:)`, filtered with
  `AVMetadataItem.metadataItems(from:filteredByIdentifier:)` by an **allow-list** of identifiers
  (common, ID3 and iTunes: title, artist, album, album artist, track, disc, dates, genre, artwork;
  [AVMetadataIdentifier](https://developer.apple.com/documentation/avfoundation/avmetadataidentifier)).
  iTunes `trkn`/`disk` are binary (number in bytes 2–3, total in 4–5, big-endian), so they're read
  from `dataValue`; ID3 `TRCK`/`TPOS` are "3/12" strings. Account and purchase items (`apID`,
  `ownr`, account kind, store ids) are never requested.
- **Shared**: both apps hand the core the same `TrackTags` shape (contracts/folder-scan.md); the
  core parses numbers, dates and genres (`TagValues`) and cleans text (R8), so both platforms agree.
- **Covers**: the front cover embedded in the album's first track (in order) that has one; else a
  picture file in the track's folder (a name containing "cover", "folder" or "front" preferred,
  else the only picture); else none (the app draws the placeholder from the album's colours). The
  app reduces it to at most 1024 px JPEG; the core keeps it through `KeptPictures` (feature 003),
  so it shows when the folder can't be reached. Pictures over 20 MB are ignored.

## R7 Playing albums and "finished" for music

- **Decision**: `Listening.playTrack(trackId)` / `playAlbum(albumId)` return a new
  `PlayPlan.LocalAlbum`: the album's playable tracks in order (opaque file references, titles,
  artist, album, kept cover path) and where to start. `ListeningSession` gains a rule set per kind:
  for music, reaching the end never marks finished; the track's progress returns to 0 and the album
  stays in progress (FR-032). Opened and time-spent events are recorded with `track_id`
  (FR-034). "Play next automatically" decides whether the next track follows (FR-031).
- **Android**: the existing `PlaybackService` (Media3 `MediaSessionService`) plays
  `content://` document URIs from the persisted grant with `DefaultDataSource`
  ([DefaultDataSource](https://developer.android.com/reference/androidx/media3/datasource/DefaultDataSource));
  `setMediaItems(tracks, startIndex, startPositionMs)` for the album
  ([playlists](https://developer.android.com/media/media3/exoplayer/playlists)). For music items the
  session's media button preferences switch from skip 15/30 to previous/next
  ([control-playback](https://developer.android.com/media/media3/session/control-playback)).
  `MediaMetadata.artworkUri` points at the kept cover file, not `artworkData`. A source error
  (card removed) is handled in `onPlayerError`: playback stops and the folder is re-checked.
- **iOS**: `AudioPlayerController` gains an album queue on `AVQueuePlayer` (current track plus the
  next one queued; MeTime keeps the list for previous)
  ([AVQueuePlayer](https://developer.apple.com/documentation/avfoundation/avqueueplayer)). The
  folder's security scope is held while any of its tracks is loaded or queued, and released when
  none is. `MPRemoteCommandCenter`: next and previous track on, skip forward and back off while
  music plays; Now Playing gets album, artist, track number and `MPMediaItemArtwork` built from the
  kept cover, with a `@Sendable` handler
  ([becoming-a-now-playable-app](https://developer.apple.com/documentation/mediaplayer/becoming-a-now-playable-app)).
- **Rationale**: Reuses feature 005's player, mini player, lock-screen and session code paths.
- **Alternatives**: `AVPlayer` with manual item swaps (a gap between tracks); one Media3 item at a
  time (loses gapless and system next/previous).

## R8 Untrusted tag text

- Text from tags is trimmed, NFC-normalised, stripped of control and bidi-override characters,
  limited to 500 characters (titles) and never treated as markup or a link (Constitution X). A
  value that's empty after cleaning counts as missing. Numbers are parsed defensively (bounds 1–999
  for tracks, 1–99 for discs).

## R9 Formats

- **Android** ([supported-formats](https://developer.android.com/media/media3/exoplayer/supported-formats)):
  MP3, AAC/M4A (ALAC device-dependent), FLAC, Ogg (Vorbis, Opus, FLAC), WAV play; WMA doesn't.
  MP3 and ADTS AAC get constant-bitrate seeking so VBR files without a seek table can be scrubbed.
- **iOS**: Apple publishes no list; MP3, AAC/ALAC M4A, WAV, AIFF, CAF and FLAC play; Ogg is not
  reliable; WMA doesn't. Each file is checked with `AVURLAsset.load(.isPlayable)` when its tags are
  read.
- Skipped files are counted per album folder by reason (can't play here, can't be read) (FR-044).

## R10 Privacy

- Only the allow-listed tags are read (R6). File names, paths, folder names and tag text never go
  to logs, crash reports or diagnostics (Constitution X); `toString()` of every new type omits
  them, as feature 005's types do. Nothing about local music makes a network request (SC-007; the
  no-network tests add an album).
- **iOS privacy manifest**: reading `contentModificationDateKey` of user-picked files is a
  required-reason API: add `NSPrivacyAccessedAPICategoryFileTimestamp` with reason **3B52.1** (and
  **C617.1** if kept-cover dates are read)
  ([required reasons](https://developer.apple.com/documentation/bundleresources/describing-use-of-required-reason-api)).
- **Export**: albums and tracks with their details, state, progress and notes, and each folder's
  display name (the user's own data, in their own file); never file references, bookmarks, grants,
  files or covers. `docs/export-format.md` gains "Album" and "Track".

## R11 Performance

- Scans run off the main thread with batches of 25 files per transaction; the Library's query gains
  one primary-key join for album rows (as shows). Target: the 900-file test card listed in under 10 s
  and fully read in under 2 minutes on a mid-range phone (SC-005); a rescan with no changes is a
  listing only.

## R12 Testing

- **Core (test-first)**: `AlbumGrouping` (keys, across folders, Various/Unknown, placeholders,
  ordering with missing numbers, dates, genres), `TagValues` (ID3 and iTunes number forms, dates,
  genre indexes), `TagText` cleaning, `AlbumMerge` (new, changed, removed, progress kept, skipped
  counts, unreachable), music `ListeningSession` rules (never finished by listening, back to 0 at
  the end, album in progress), migration 5 → 6 with every fixture, export additions.
- **Fixture audio**: `scripts/make-music-fixtures.sh` generates a few seconds of silence as MP3 and
  M4A files with known tags and a small cover (ffmpeg), plus an untagged file and a WMA-named
  unplayable file; the results (a few KB each) are committed under each app's test resources. The
  owner's own music is never committed.
- **Apps**: Android instrumented tests pick a fixture folder through a test hook (SAF can't be
  driven from tests), iOS UI tests through a debug override that imports a fixture folder; both
  check the album card, the album screen, play and next track, unreachable and back.
- **Manual**: the owner's SD card on the Pixel 7 (via its card reader or a copy in Music) and the
  iPhone simulator (the card's folders copied into the simulator's Files).

## R14 Album covers online (constitution 2.6.0, owner's decisions 2026-12-21 and 2026-12-22)

Many files carry no cover, or one too small to look sharp (the test card's Pink Floyd albums: 100 and
200 pixels, three with none). The owner asked for sharp covers from online sources that need no
signed agreement for a paid app.

- **Decision**: Wikidata's search, then the Cover Art Archive. One album at a time, one request at a
  time with 1.5 s between them: (1) `www.wikidata.org/w/api.php?action=query&list=search` with the
  album's tagged name (disc and edition marks left out) and its artist, limited to items that have a
  MusicBrainz release group (`haswbstatement:P436`); (2) `wbgetentities` for the hits' names,
  descriptions and release groups; the item chosen must be described as by the artist (what follows "by" in its
  description, when it has one; the band's leader before "&" only when that name has two words or
  more and no item is by the full artist), share at least half its name's words with the tagged
  name, and have every number of the tagged name ("Now 45" is never "Now 47"; a short range such
  as "1980–81" counts as both years); albums by "Various Artists" are not looked up; (3)
  `coverartarchive.org/release-group/<id>/front-1200` (else `front-500`), which redirects to the
  Internet Archive. Tested on the card's albums: 9 of 11 found, every Pink Floyd album included.
- **Terms**: Wikidata's data is CC0 ("anyone can use it for any purpose", wikidata.org
  Wikidata:Licensing). The Cover Art Archive needs no key or signup and has no rate limits ("There
  are currently no rate limiting rules in place", musicbrainz.org/doc/Cover_Art_Archive/API); its
  images stay their owners' ("Use the images at your own risk"). The images are served by the
  Internet Archive, whose Terms of Use (archive.org/about/terms, read 2026-12-22) say access "is
  granted for scholarship and research purposes only" and must be "noninfringing or fair use", so
  the published terms don't clearly allow a paid app. Owner's decision (2026-12-22): keep the
  Cover Art Archive in development builds and ask MetaBrainz (which runs it) in writing whether a
  paid app may fetch covers for albums its users own; the answer is a release blocker
  (docs/roadmap.md). If the answer is no, the lookup is turned off in the release (the setting's
  default and the call after scans are the only switches) and covers come from the files only.
  Wikimedia's User-Agent policy asks
  for "an informative User-Agent string with contact information"; clients without one are
  throttled hard (seen while testing: `Retry-After: 1000`). The app sends
  `MeTime/<version> (<public contact>)`, nothing else about the device or user.
- **Rejected**: MusicBrainz's own search ("Non-commercial use of this web service is free"; a paid
  app needs a plan); Deezer ("absent a separate written agreement … shall not … derive … revenue"),
  Spotify (cover art only with a link back to Spotify), Last.fm (non-commercial only), Discogs
  (images are restricted data); the iTunes Search API (art only to promote iTunes purchases);
  Wikipedia's covers (fair use on Wikipedia, not reusable); ListenBrainz (needs a user token).
- **When**: after each scan, for albums in the Library with a tagged title and one artist, whose cover
  from the files is missing, unknown in size or under 1,000 pixels, and that were never looked up.
  "Found" and "none" are kept in the item's metadata (`cover_lookup`; "none" with the matching
  rules' version, `cover_lookup_v`), so an album is asked about once: again only when the user
  picks its folder again (the user asking again) or an update raises
  `MUSIC_COVER_MATCHER_VERSION` (a "none" without a version counts as older). Only answers about
  the album itself mean "none": a search that works and finds no usable hit, no matching item, a
  404 from the search, no front cover in any size (404, too large or not a picture), the Internet
  Archive refusing that one item (403), or an API error about the request ("request_too_long").
  Anything that is the service's trouble ends the run with nothing recorded: busy (429, 5xx,
  Wikidata's "ratelimited" or "maxlag"), unreachable (timeout, no network) or refusing the request
  (any other 4xx from Wikidata or coverartarchive.org, a blocked redirect, a body too large or not
  JSON); no run starts for 15 minutes, doubling after each such run in a row up to a day, or as
  long as the service's Retry-After asks (seconds or a date, also at most a day; in memory). A 5xx
  from the Internet Archive after the Cover Art Archive's redirect is about that album's picture
  (review M4): the run goes on, the album is tried again on later runs (`cover_attempts`), and
  after 3 such runs it counts as "none". The search text is cut to 200 characters.
- **No `maxlag`**: Wikimedia's API etiquette suggests `maxlag` for bots; tried live on
  2026-12-22, Wikidata refused every read with "maxlag: Waiting for wdqs1020: 27.15 seconds
  lagged", because maxlag also waits for the query service's replicas, which only matters to
  edits. The lookup only reads, one request at a time with 1.5 s between them, and stops on any
  busy answer, honouring Retry-After. Cover requests let OkHttp negotiate gzip (Wikimedia asks
  clients to); the byte cap counts the unpacked body. Details lookups still ask for the body as is. A found cover is stored only if the album still wants
  one when it arrives (not deleted, no sharp cover from a rescan meanwhile, the setting still on);
  closing the library or Erase all data cancels the run, request in flight included. The setting
  "Find album covers online" (on by default) stops it at once: turning it off cancels the run and
  its request, and the setting is read again before every request. Release builds don't run the
  lookup or show the setting until MetaBrainz confirms (`BuildVariantHooks.MUSIC_COVERS_ONLINE_ALLOWED`,
  checked by `scripts/check-release-android.sh`).
- **What's sent**: only the album's and artist's names from the tags, in the search; never file or
  folder names, paths, track lists or anything else from the library. No cookies, referrer or
  language. Covered by `MusicCoversTest` (addresses asked, nothing when the setting is off).
- **Later**: an artist + album → release group index built from MusicBrainz's CC0 data dumps,
  hosted as a static file, would avoid Wikidata's search entirely (better coverage, no per-device
  search). It needs a MeTime-hosted file, which the constitution treats as a MeTime server (its own
  amendment).

## R15 The artist's photo when there's no cover (constitution 2.7.0, owner's decision 2026-12-23)

Some albums (incomplete ones, compilations made at home) have no cover in their files and none in the
Cover Art Archive. The owner asked for the artist's photo instead.

- **Decision**: after the covers, for albums with no picture whose cover lookup ended in "none":
  (1) Wikidata's search for the tagged artist among items with a MusicBrainz artist ID
  (`haswbstatement:P434`), so museums, statues and songs named after the artist never match;
  (2) the hits' labels and aliases (`wbgetentities`, in the languages music tags are commonly
  written in): at least 0.75 of the words shared, where one letter's difference counts 0.9 beside an
  identical word; (3) the item's picture (`wbgetclaims`, P18: asked alone, because all of a famous
  artist's claims can pass the 512 KB answer cap); (4) Wikimedia Commons' `imageinfo` for the
  picture's address, author and licence; (5) the picture, 960 pixels wide.
- **Several artists with the name** (checked live: "Nirvana", "Genesis"), or more hits than the 50
  read: the album's title, then up to 3 song titles, are searched among those artists' works
  (`haswbstatement:P175=Q…|P175=Q…`). Only works really called that count, and the first title that
  exactly one of them performed decides (never when works were left unread).
- **No artist with the name** (a misspelling, "… Orchestra"): the same titles are searched among all
  works with a performer (P175). A performer is taken only if the tag may be another way to write
  their name: every word of the shorter name is in the other (up to two letters apart), and a longer
  tag adds only words like "Orchestra" or "Dr". Songs alone would show the original artist on a covers
  album, so acts tagged tribute, karaoke, plays and the like aren't looked up by songs at all.
- **Otherwise** no photo: the wrong person's is worse than the placeholder.
- **Terms** (read 2026-12-23): Wikidata's data is CC0. Commons' files "may be freely reused subject to
  certain restrictions" (Commons:Reusing content outside Wikimedia), without asking, when the
  author is credited and the licence named. Only public domain, CC0, CC BY, CC BY-SA, "Copyrighted
  free use", "No restrictions" and Attribution pictures are used; the album's screen shows the author
  and licence and opens the picture's Commons page. Commons also warns that people have personality
  rights apart from copyright: a point to check before release (docs/roadmap.md).
- **Size**: 960 is one of the widths Wikimedia serves (mediawiki.org/wiki/Common_thumbnail_sizes);
  the address comes from `imageinfo`, as other widths are refused.
- **When**: once per album, in the same run, with the same pauses, setting, back-off and
  development-builds-only switch as R14. `artist_photo_v` records the matching rules' version; picking
  the folder again asks again, and raising it corrects photos an older version stored. A 500 for the
  photo itself is tried in 3 runs; a busy or refusing server (429, 503, 403) stops the run.
- **Rejected**: always sending song titles (the name alone settles most artists); Wikidata's query
  service (lags, and meant for heavier queries).

## R13 Delivery

- Both platforms in this feature (Constitution IV): core first, then iOS and Android in parallel,
  each behind nothing (no feature flag), merged when both work.
