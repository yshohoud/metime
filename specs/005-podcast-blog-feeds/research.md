# Research: Podcasts and blogs from their feeds

Feature 005. Each section: **Decision**, **Rationale**, **Alternatives considered**. References to
"spec" mean [spec.md](./spec.md); "003" and "004" mean those features' specs and research.

## R1. Shows are Library items; episodes are their own table

**Decision**: A show is a `content_item` with the new kind `show` (source `rss`), so it takes part
in the Library feed, ordering, delete with undo, playlists, export and erase with no change to
those paths. Its feed-specific data lives in a new `feed_show` row keyed by the item's id. Episodes
live in a new `feed_episode` table, never in `content_item`. Engagement events for an episode are
recorded against the show's item (`item_id`) with a new nullable `episode_id` column, so Insights
can count by show and by episode, and deleting a show cascades to its episodes and history the same
way as any item.

**Rationale**: The spec's rule "a show appears in the Library as one item, never one per episode"
(FR-002) then holds by construction: no existing Library query can surface an episode by mistake. A
show with 1,000 episodes adds one row to the Library's queries, not 1,000, so the 10,000-item
performance budget is unaffected. Episode state and progress follow the same rules as items (core
functions shared by both, R8).

**Alternatives considered**:
- *Episodes as child `content_item` rows with a `parent_id`*: reuses state, progress and events
  directly, but every existing query (feed pages, counts, playlists, export, identity backfill,
  lookups, duplicate detection) would need `parent_id IS NULL`, and one missed filter leaks
  thousands of episodes into the Library. The unique identity index would also clash with a
  separately saved episode of the same podcast, which the spec keeps separate.
- *A separate "shows" area outside the Library*: contradicts the request (one item in the Library).

## R2. Reading RSS and Atom: `xmlutil`'s pure-Kotlin reader in the core

**Decision**: Parse feeds in the shared core with `io.github.pdvrieze.xmlutil:core` (its
`KtXmlReader`, a pure-Kotlin streaming pull parser, the same code on Android and iOS). The parser is
used as a pull reader only, with no DTD processing and no entity expansion beyond the five XML
built-ins and character references. `FeedParser` maps RSS 2.0 (with the `itunes:`, `content:`,
`media:`, `podcast:` and `atom:link` extensions) and Atom 1.0 to one `ParsedFeed`. Contract:
[contracts/feed-format.md](./contracts/feed-format.md).

**Rationale**: Constitution IV wants feed rules written once; a shared parser gives both platforms
the same episodes in the same order (SC-009). A pull parser handles 20 MB feeds without building a
tree. `KtXmlReader` doesn't resolve external entities or DTDs, which closes XXE and "billion laughs"
(Constitution X). It's an actively maintained Kotlin Multiplatform library.

**Alternatives considered**:
- *Hand-written scanner like feature 003's `Html`*: fine for a few meta tags, risky for full XML
  (CDATA, namespaces, entities, encodings); more code to own.
- *Platform parsers (`XMLParser`, `XmlPullParser`) behind an adapter*: two implementations to keep
  in step, and different entity behaviour by default.
- *Kotlinx-serialization XML*: overkill; feeds are too irregular for a fixed schema.

## R3. Who fetches: the core plans, the apps fetch (as feature 003)

**Decision**: Follow the details-lookup pattern (003 contracts/details-lookup.md). The core's
`ShowRefresher` plans a `FeedFetch` (address, conditional headers, byte cap, whether to sign in);
each app's existing HTTP adapter (`OkHttpDetailsFetcher` / `URLSessionDetailsFetcher`, extended
with `fetchFeed`) performs it with the same hygiene (https only, no cookies, no cache, no referrer,
the neutral `MeTime/<version>` agent, at most five redirects, a time limit and a byte cap) and hands
the bytes back; the core parses and merges in one transaction. Requests:
[contracts/feed-fetch.md](./contracts/feed-fetch.md).

**Rationale**: One place decides what may be sent (review invariants 7 and 21); the no-network
tests and the fakes already exist for this adapter; apps stay thin (Constitution VIII).

**Limits**: feed body cap 20 MB (large podcasts with thousands of episodes reach 5–15 MB); 30 s
total time limit; conditional `If-None-Match` / `If-Modified-Since` from the last answer (FR-064).

**Alternatives considered**: a Ktor client in the core: a third HTTP stack and a new dependency
when both apps already have a vetted one.

## R4. Feed addresses are https only

**Decision**: Feeds and episode files are fetched over https only. An `http` address is upgraded
to `https` before the first request; if the server has no https, MeTime says it can't read the feed
securely and offers "Open in browser". Credentials are never sent unencrypted (FR-021, scenario
2.4 holds trivially). Measured against the 50-feed fixture set (SC-002) during the quickstart; if
http-only feeds turn out to matter, that comes back as a decision (Open Decision 1 in the plan).

**Rationale**: iOS App Transport Security blocks http without a broad exception that App Review
asks to justify; http would also reveal to the network which podcast and episode someone plays.
The large hosts (Apple-listed podcasts, Substack, WordPress.com, Ghost, Medium, Blogger) all serve
https today.

**Alternatives considered**: an ATS exception for media (`NSAllowsArbitraryLoadsForMedia`) and
plain-http feeds without credentials: more compatible, but weaker privacy and an App Review
justification; kept as the fallback if the measurement says so.

## R5. Credentials: platform secure store, sent only to the feed's own host

**Decision**:
- **Store**: a new `CredentialStore` platform adapter (Constitution VIII), keyed by the show's item
  id. iOS: Keychain `kSecClassInternetPassword` (server = feed host, account = username),
  `kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly`, app-only access group (the Share Extension
  never needs it). Android: an AES-GCM key in the Android Keystore (non-exportable), encrypting a
  small credentials file in `noBackupFilesDir`.
- **Never in the library**: the database holds only `needs_sign_in` and the username's presence
  flag, never the password; export, logs, diagnostics and crash reports never see it (FR-021).
- **Device only**: "ThisDeviceOnly" and no-backup mean credentials don't travel in backups or to a
  new phone (Constitution III, moving to a new phone: library yes, secrets no). On a restored phone
  the show says "Sign in again" (FR-022 path).
- **Sending**: only to the feed's own host (exact host match, https, including redirects that stay
  on that host). Basic and Digest (RFC 7617, RFC 7616 with MD5 and SHA-256) are both answered
  *after* the server's `401` challenge, never preemptively to a host that hasn't asked. The core
  builds the `Authorization` header from the challenge (`AuthChallenge` in the core, okio's hashes)
  so both platforms answer identically; the fetcher retries once with it. Episode files on the same
  host get the same treatment from the players (R9).
- **Address with a user and password in it** (`https://user:pass@host/feed`): on add, the core
  strips them out of the address and stores them as the show's credentials; the saved address never
  contains them.
- **Deleting a show**: its credentials are removed from the store at once and held in memory for
  the Undo window; Undo writes them back. If the app is closed during that window they're gone and
  the restored show asks to sign in again (safe side). Erase removes every stored credential.

**Rationale**: Constitution III (Keychain/Keystore) and X (secrets never in URLs, logs or code); one
header builder for parity; challenge-first avoids sending a password to a host that never asked.

**Alternatives considered**:
- *Preemptive Basic auth on every request*: sends the password even when not needed.
- *Platform auth handling only (URLSession challenges, an OkHttp `Authenticator` plus a digest
  library)*: two behaviours and a new Android dependency for Digest.
- *Synchronising credentials through iCloud Keychain*: leaves the device; not allowed without the
  sync feature and its own consent.

## R6. Adding a show: three ways in, one path

**Decision**: `Shows.add(address, credentials?)` in the core is the only way a show is created:
1. **In the app** ("Add podcast or blog", FR-010): the core fetches the address. If it's a feed,
   the show is created from it. If it's an HTML page, the core looks for
   `<link rel="alternate" type="application/rss+xml|atom+xml">` (linear scan with feature 003's
   `Html`) and offers the feeds it finds. If the server asks for a sign-in, the add screen asks for
   it there and then. A page that announces none (many podcast directory and show pages) is
   read again, with no new request, for feeds it links in its text (`<a href>` whose address looks
   like a feed: `/rss`, `/feed`, `.rss`, `.atom`, `…feed….xml`) or names in its own data
   (`"feedUrl":"…"`); one is followed, several are offered. An Apple Podcasts show link pasted here
   asks Apple's lookup, as when it's shared (point 2), and isn't fetched itself.
   Since 2026-12-18 the entry is "Add item" and takes any link (`AddLink`). A link to one post, video
   or episode of a known app (`LinkScope.isSingleItem`) is saved through `Capture` at once,
   with no request first. Any other address is read as above, but only a home page, a top-level page,
   a podcast directory's page or a YouTube channel can become a show: articles and deeper pages
   announce their site's feed too, and it's the page that was pasted (its card offers "Follow blog or
   podcast"). Whatever gives no show is saved through `Capture`, offline included.
2. **From the share sheet** (FR-013): `SourceRecognizer` gains the show forms: a feed address
   (feature 003's existing `rss` rule, now kind `show`), and an Apple Podcasts show link
   (`podcasts.apple.com/…/id<digits>` without `?i=`, which is an episode). Capture saves the item at
   once as kind `show` with a pending `feed_show` row (Constitution II: local first, no network
   before saving). The first refresh (immediately when online, as feature 003's lookups) fills it
   in. For Apple Podcasts links, the refresh first asks Apple's public lookup
   (`https://itunes.apple.com/lookup?id=<id>&entity=podcast`) for `feedUrl`, the source's own
   public details service that Constitution III v2.2 allows. A sign-in the share can't ask for is
   asked for when the show is first opened (scenario 5.4).
3. **"Follow as a blog"** on a saved web link (scenario 5.3): offered in the card menu when the
   item's page, already fetched by feature 003's lookup, announced a feed (`DetailsParser` records
   the announced feed address in the item's metadata). Choosing it calls `add` with that address.

**Duplicates** (FR-014): a show's identity key is its normalised feed address after redirects;
adding one already in the Library returns the existing show.

**Rationale**: One creation path means one set of rules for duplicates, credentials and the first
"new" count.

**Alternatives considered**: guessing `/feed` and `/rss` paths when no feed is announced: extra
requests to the user's site for little gain, and the user can paste the feed address.

## R7. Merging a refresh: identity, new, removed, moved

**Decision** (`FeedMerge`, pure function, test-first):
- **Episode identity** within a show: the item's `guid` (RSS) or `id` (Atom), trimmed; else its
  enclosure address; else its link; else a hash of title and date. Unique per show.
- **New episodes** are inserted with `is_new = 1`, except on the show's **first** fill, where only
  the newest is new (FR-033).
- **Changed episodes** (title, summary, content, date, length, file address, artwork) are updated
  in place; state, progress, `is_new` and history are kept (scenario 4.4).
- **Episodes no longer in the feed**: deleted if never touched (unplayed, no progress, no events,
  not finished); otherwise kept with `in_feed = 0` (FR-061). Feeds that only list their latest N
  items therefore keep everything the user used.
- **304 Not Modified** changes nothing but `last_checked_at`.
- **Moved feeds** (FR-063): a permanent redirect (301/308) or `itunes:new-feed-url` updates the
  saved address. If the new host differs and the show has credentials, the credentials are
  removed, the show is marked `needs_sign_in`, and nothing is sent to the new host until the user
  signs in.
- **Caps** (owner's decision, 2026-12-04): at most 1,000 episodes kept per show: the newest 1,000
  by date (feed order for undated ones), plus every older episode the user has used, which is never
  dropped. Untouched episodes past the limit aren't inserted, or are deleted when newer ones push
  them out; the show records `older_not_kept = 1` so its screen can say so. Content per episode
  capped at 512 KB after sanitising (R10).
- **Counts** (`episode_count`, `new_count`) are kept on `feed_show` in the same transaction so the
  Library card needs no join over episodes.

**Rationale**: Lossless for anything the user did (Constitution I/II spirit; spec FR-061), cheap
Library reads, deterministic for parity tests (same fixture → same rows on both platforms).

## R8. Episode state and the listening session

**Decision**: A new `ListeningSession` in the core, the counterpart of feature 004's
`ViewingSession`, owns playback rules; the app's player reports only facts (`started`, `position`
ticks every second while playing, `paused`, `ended`, `failed`, `stopped`). Rules:
- **Opened**: one `opened` event (with `episode_id`) when playback first starts in a session;
  marks the episode not new.
- **Progress**: written every 10 s while playing and at every pause or stop; the episode becomes
  `in_progress` after 10 s of play (as feature 004's 10 s rule).
- **Resume**: from the saved position minus 5 s (scenario 1.7), never below 0.
- **Finished**: when the player reports the end, or the user stops within the last 15 s (or the
  last 2% for episodes over 12.5 minutes); progress resets so the next play starts at 0 (FR-043).
- **Time spent**: measured listening time (playing, at any speed, counted in wall time),
  `is_estimated = 0`, recorded at each pause/stop/end for at least 2 s of play (FR-045; MeTime's own
  player, unlike source players in feature 004).
- **One at a time** (FR-044): the core keeps at most one live `ListeningSession`; starting another
  closes the first (its position saved).
- **Length**: the player's duration replaces a missing or different feed length.
Posts in the reader use feature 004's viewing rules (10 s to in progress, time on screen estimated)
via `ViewingSession`, extended to accept an episode.

**Rationale**: Same split as feature 004: rules in the core (parity, test-first), facts from the
platform.

## R9. Playing audio and video on iOS

**Decision**: `AVPlayer` owned by a single app-level `AudioPlayerController` (`@MainActor`,
`@Observable`) in `AppModel`:
- `AVAudioSession` category `.playback`, mode `.spokenAudio`; `UIBackgroundModes` gains `audio`.
- Lock screen and Control Centre: `MPNowPlayingInfoCenter` (title, show, artwork, elapsed,
  duration, rate) and `MPRemoteCommandCenter` (play, pause, toggle, skip back 15, skip forward 30,
  change position, change rate). Headphones and CarPlay's standard controls come through the same
  commands.
- Interruptions and route changes (`AVAudioSession.interruptionNotification`,
  `routeChangeNotification` with `oldDeviceUnavailable`) pause and save the position (scenario
  1.11).
- **Now playing bar**: SwiftUI `TabView`'s `tabViewBottomAccessory` (iOS 26), the system's own
  place for a mini player above the tab bar (Liquid Glass); tapping it opens the full player as a
  sheet.
- **Full player**: artwork, title, show, scrubber, elapsed/remaining, ±15/30 s, play/pause, speed
  (0.8–2.0× in 0.1 steps), "Mark as finished", show notes. Video episodes use
  `AVPlayerViewController` in a full-screen cover; video plays in the foreground only (no
  background video in this feature).
- **Signed-in files**: an episode file on the feed's own host is played through `AVURLAsset` with
  an `AVAssetResourceLoaderDelegate` that answers the authentication challenge with a
  `URLCredential` from the `CredentialStore` (persistence `.forSession`), only for that host.
- **Streaming only**: no downloads; `automaticallyWaitsToMinimizeStalling = true`.

**Android (User Story 6)**: AndroidX Media3 (`media3-exoplayer`, `media3-session`) with a
`MediaSessionService` (foreground service type `mediaPlayback`), the media notification and
lock-screen controls, `OkHttpDataSource` with the same credential rule, and a Compose mini player
above the navigation bar. Planned now so the core API fits both; built after iOS is right.

**Rationale**: These are each platform's own media stacks and conventions (Constitution IV:
native mechanisms; UX: native foundation).

**Alternatives considered**: playing episodes in the embed viewer (a web `<audio>` element):
no lock-screen controls, no background audio, and fragile in a web view.

## R10. Showing feed content: one sanitizer in the core, a locked web view per app

**Decision**:
- **Sanitising** (`FeedContentSanitizer`, core, linear, test-first): episode descriptions, show
  notes and post bodies are reduced to an allow-list: `p br hr h1–h6 strong b em i u s blockquote
  pre code ul ol li a figure figcaption img table thead tbody tr th td sup sub`. Only `href`
  (`https`/`http`/`mailto`), `src` (`https` only), `alt`, `title`, `width`, `height` attributes
  survive. Everything else (script, style, iframe, object, embed, form, input, event handlers,
  `javascript:`/`data:` URLs, SVG, MathML, comments) is removed. Embedded media (`iframe`, `video`,
  `audio`) become a link to their address. Result capped at 512 KB.
- **Plain text** for lists and cards: the sanitised content flattened to text (first 300
  characters for an episode row's summary).
- **Reader** (blog posts, show notes; spec FR-050): each app shows the sanitised HTML in a
  `WKWebView` / `WebView` with JavaScript off, a non-persistent data store / no cookies, no file
  access, `<meta name="referrer" content="no-referrer">`, and a CSP of
  `default-src 'none'; img-src https:; style-src 'unsafe-inline'`, wrapped in a template that uses
  the system font and the dynamic-type size, light/dark colours from the theme. Taps on links are
  intercepted and open in the in-app browser (feature 004). Pictures load only when the post is
  opened (FR-051).
- **Summary only**: if the feed gave only a summary (`description` / `atom:summary` and no
  `content:encoded` / `atom:content`), the reader shows a "This is a summary. Read the full post on
  the web" banner with "Open in browser" (scenario 3.3).
- **Offline**: post text comes from the database, so the reader works offline; remote pictures
  show their alt text.

**Rationale**: Constitution X (no script in MeTime's context), FR-051, and one sanitiser for both
platforms. A web view with script disabled renders real HTML (tables, lists) faithfully, unlike an
attributed-string conversion.

**Alternatives considered**: `NSAttributedString(html:)` / `Html.fromHtml`: runs WebKit on the
main thread on iOS, loads remote resources synchronously, and drops much formatting.

## R11. When feeds are checked

**Decision** (spec FR-060, clarified answer B):
- On add, on opening the show's screen, and on pull to refresh: always (once per screen opening).
- When the Library is shown: for shows **on or near the screen** (the same window feature 002
  uses to load pictures) whose last check is more than 4 hours old; at most 4 checks at a time,
  each show at most once per 4 hours. This applies Constitution III's "only when the feature needs
  it (for example only for items on or near the screen)" to the clarified answer; a show far down
  the Library is checked when the user scrolls to it or opens it. Spec FR-060 and scenario 4.2 are
  updated to say "on or near the screen".
- Never in the background or while MeTime isn't open.
- Offline: no attempt; a failed check is retried at the next trigger, not on a timer.

**Rationale**: Fresh "new" counts where the user is looking, within the constitution's network
limits, with no background work.

## R12. Library card for a show

**Decision**: The card gets a collection treatment on both platforms: the show's artwork with two
offset "stacked" layers behind it (drawn from the artwork's own palette via the colour engine), a
type label ("Podcast" or "Blog"), "214 episodes", and a "3 new" badge in the accent colour when new
episodes exist. Screen readers read "Podcast, <title>, 214 episodes, 3 new". `FeedItem` gains
`show: ShowSummary?` (type, episode count, new count, sign-in needed, last check failed); the feed
query joins `feed_show` by primary key (one row per show, no aggregate). The card menu gains "Mark
all as seen" and "Sign in…" when needed; "Mark as finished" isn't offered for shows (FR-004).

**Rationale**: Visible at a glance (SC-007) while keeping the Library's look; uses the
content-driven colour identity the constitution asks for.

## R13. Data that leaves the device

**Decision**: New requests, all "needed for app functionality" or "content the user opens"
(Constitution III v2.3.0/2.4.0), with no cookies, referrer or identifiers:
- the show's feed address (and redirects), when a check is due (R11);
- Apple's public podcast lookup, once, for an Apple Podcasts show link (R6);
- the show's artwork, once, kept like feature 003's pictures; episode artwork when on screen;
- episode files when the user plays them; post pictures when the user opens a post;
- the user's credentials, only to the feed's own host after its challenge (R5).
Nothing else; no feed address, title or episode is ever logged or sent in diagnostics. The
no-network tests gain a case: a library with a show and every setting off makes only the feed and
artwork requests, to the fake feed host only. `docs/store-privacy.md` gains a "Podcasts and blogs"
paragraph; App Privacy and Data safety declarations are unchanged in kind (no collection by
MeTime).

## R14. Export, erase and backup

**Decision**:
- **Export** (`docs/export-format.md`, additive, format version minor bump): each show item gains
  `show` (feed address, type, author, description, web address, last checked, and
  `feedAddressMayBePrivate: true` when the address carries a user, or a query parameter named like
  a key: `key`, `token`, `auth`, `secret`, `password`, `sig`, or a path segment of 24+ random-looking
  characters) and `episodes` (identity, title, date, length, file and web address, state, progress,
  finished, in feed). Post bodies aren't exported (they're the publisher's content, refetchable).
  Credentials are never exported.
- **Erase**: removes `feed_show`/`feed_episode` with the library and every credential in the
  `CredentialStore`.
- **Backup**: the new tables are in the library file, so they follow Constitution III's moving rule;
  credentials don't (R5).

## R15. Platform phasing (Constitution IV)

**Decision**: Build order core → iOS → Android. Every rule (parsing, merge, new/finished, check
timing, sanitising, auth headers, listening session) is in the core with shared tests, so the
Android phase is UI and media plumbing only. The feature branch may merge to `main` after the iOS
phase with Android's entry points hidden (no "Add podcast or blog" and shows open as today's links
on Android), and the feature is marked complete only after the Android phase merges. Recorded in
the plan's Complexity Tracking.

**Rationale**: The user asked for iOS first; the constitution allows a documented interim state but
not a permanent difference.

**Alternatives considered**: one long-lived branch until Android is done: against the constitution's
"small pull requests" and harder to review.
