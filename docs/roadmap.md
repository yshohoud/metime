# MeTime roadmap

Features agreed for future releases. Each gets its own Spec Kit feature (`/speckit-specify`) when
its turn comes; nothing here is committed scope until then. The constitution's Platforms rule
covers iOS and Android phones and tablets; a spec that adds a new platform must say so explicitly
and explain how Constitution IV (parity) applies.

## Planned

### Watch apps: Apple Watch and Wear OS

Both together, so Constitution IV parity holds.

- **Listening companion**: play, pause and skip the Up next queue or a playlist; Now Playing;
  mark as finished; downloaded audio synced to the watch for phone-free listening.
- **Me time sessions**: start and stop a session from the wrist, giving *measured* time spent for
  Insights (resolves the open question of measuring time when playback happens in another app;
  stored with `engagement_event.is_estimated = 0`). Optional, opt-in logging to Apple Health / Health
  Connect as mindful minutes.
- **Glances**: complications, Smart Stack and Tiles ("3 things saved for tonight", "45 min of me
  time this week"). No streaks or guilt nudges (Constitution VI).
- **Voice notes**: dictate a note on the item you're listening to.
- **Architecture**: SwiftUI (watchOS) and Compose for Wear OS on the shared Kotlin Multiplatform
  core (add watchOS and Wear targets). The watch keeps a small subset of the library and syncs
  with its phone directly (WatchConnectivity / Wearable Data Layer), with no account or server
  (Constitution I). The phone stays the source of truth.
- **Depends on**: Up next / playback and downloads on the phone. Consider phone-side "me time"
  sessions (timer or Live Activity / ongoing notification) in the same release.

### Desktop browser extensions: Chrome, Edge and Safari

Save the page, video or podcast you're viewing on a computer, without your phone.

- One WebExtensions codebase for Chrome and Edge; Safari as a Safari Web Extension (macOS app
  wrapper, distributed through the Mac App Store).
- Toolbar button and context menu: "Save to MeTime", with an optional note.
- **Constraint**: a browser has no on-device MeTime library, so saves must reach the user's phone.
  Options to settle in the spec:
  - through the user's account and sync (needs the accounts and sync feature first; the account
    stays optional for phone-only users, Constitution I);
  - or pairing with the phone without an account (for example a QR-code pairing over the sync
    service, or a local handoff), queueing saves until the phone picks them up.
- Saves must be lossless (Constitution II): queued locally in the extension until confirmed.
- Captured URLs and titles are untrusted input (Constitution X); the extension asks only for the
  permissions it needs (active tab on click, no access to all sites).
- Constitution amendment or spec note needed: the Platforms rule currently puts desktop and web
  clients out of scope unless a spec adds them.
- Shared code: the extension is TypeScript; URL parsing and source detection should match the
  core's rules (a Kotlin/JS or Kotlin/Wasm build of the shared core, or shared contract tests).

### Insights: TODO carried from feature 003

- **Remove items marked as deleted.** Feature 003 (spec FR-037) marks deleted items instead of
  removing them, so their history still counts in Insights. The Insights feature decides when
  they are removed from the library for good: only after their history has been aggregated, so
  removal never changes any Insights figure. Also build spec 003 FR-035: where Insights list the
  items behind a figure, a deleted item shows as "Deleted item" with its kind and source. Until then they stay on the device, complete
  (title, address, notes, history), and are removed only by Erase all data. Decide too whether a
  "recently deleted" view should come first.

### Spotify player: TODO before release

Spotify podcast episodes play in MeTime's embed viewer through Spotify's iFrame API and resume
where the user was; MeTime records no events for them (Spotify Developer Policy III.13). Before
release:

- Confirm with counsel that keeping an episode's place on the device, only to resume it (expiring
  30 days after the player last reported it), is allowed under Policy III.13 and Terms IV.3.1.
- Check whether embedding needs a Spotify developer account and client ID (Terms VI.1.1, Policy
  VII.1.1), and whether the 2014 Widget Terms apply to the iFrame API.
- End user terms and privacy policy wording Spotify requires (Terms V.11–V.12).
- Spotify attribution (Policy II.4.a, Design: Attribution): the embed shows Spotify's logo; check
  that's enough in MeTime's viewer and that "Open in Spotify" may read "Open Spotify".
- Whether full episodes play without a Spotify sign-in on both platforms (not documented).

### Brand logos on cards: TODO before release

Library cards show YouTube, TikTok, Instagram, Facebook, X, Threads, Spotify and RSS with their
own logos, full colour, at 24 points (`design/brands/README.md`). Before release:

- Check each brand's current guidelines for minimum size and clear space at 24 points
  (Spotify's 21-pixel minimum is met; Instagram, YouTube, TikTok, X and Threads not yet checked),
  and that the black tile behind Spotify, TikTok, X and Threads is allowed.
- Spotify: the logo is never seated next to content from similar services (Spotify Design
  guidelines); cards from other podcast apps can sit beside it, so confirm a source icon is fine.
- The feed icon is Mozilla's (MPL 1.1 / GPL / LGPL, chosen: MPL 1.1): add it to both apps'
  open-source notices with where its source is available.
- Meta (Facebook, Instagram, Threads) terms were accepted when downloading the packs; confirm
  they cover showing the logo as a source label in an app.

### Share straight into a playlist (Direct Share)

One sharing shortcut per playlist (for example "Weekend watching"), so the share sheet's top row
can save into a playlist in one tap; each reports its use with `reportShortcutUsed`. Needs saving
into a playlist from a share (feature 003 saves to the Library only).

### Album covers online: TODO before release (feature 007)

Covers for music albums come from Wikidata's search and the Cover Art Archive (spec 007 research
R14). Before release:

- **Release blocker:** written confirmation from MetaBrainz (which runs the Cover Art Archive) that
  a paid app may fetch front covers for albums its users own (constitution 2.6.0). The covers are
  hosted by the Internet Archive, whose terms say "scholarship and research purposes only". Owner
  sends the request (draft below); keep the reply with research R14. If the answer is no, or there's
  no answer by release, turn the lookup off in the release and remove the setting.

  Draft request (send through metabrainz.org/contact):

  > Subject: Cover Art Archive use in a paid music app
  >
  > Hello MetaBrainz team,
  >
  > I'm building MeTime, a save-for-later app for iOS and Android that will be sold as a paid app. Users can add music albums from their own device storage (files they own). When an album has no cover, or only a tiny one, the app looks up its front cover once:
  >
  > 1. It searches Wikidata for the album and artist names from the file's tags, to find the album's MusicBrainz release group ID (Wikidata's CC0 data; we don't use the MusicBrainz web service).
  > 2. It fetches one front cover from coverartarchive.org/release-group/<id>/front-1200 (or front-500).
  > 3. It keeps that picture on the user's device, shows it only to that user next to their own album, and never asks again for that album.
  >
  > Requests are one at a time with a pause between them, and they carry a User-Agent naming the app, its version and a contact address. We send nothing about the user. We don't redistribute or resell the images.
  >
  > The Cover Art Archive page points to the Internet Archive's Terms of Use, which say access is for "scholarship and research purposes". Could you confirm whether a paid app may use the Cover Art Archive in this way? If it needs a commercial arrangement or support, we're happy to discuss it.
  >
  > Thank you for running the archive.
  >
  > <your name>
  > MeTime, <public contact address>

- Artists' photos (research R15) don't depend on MetaBrainz, but share the covers' switch. Before they
  ship: check whether showing living artists' photos in a paid app needs more than the licence
  (personality rights), and declare the song titles sent with the album and artist names in both
  stores' privacy answers.
- Replace the placeholder contact in `MUSIC_COVER_CONTACT` (`shared/.../music/MusicCoverFetcher.kt`)
  with MeTime's real public support address or page. Wikimedia's User-Agent policy requires a
  contact, and throttles clients without a working one.
- Publish the "Album covers" privacy policy text (`docs/store-privacy.md`).
- Only if the lookup ships: update Google Play's Data safety form (Files and docs, collected and
  shared, ephemeral, optional, app functionality) and, once iOS runs it, Apple's App Privacy answers
  and the privacy manifest (Other User Content, not linked, app functionality), as
  `docs/store-privacy.md` says.
- When MetaBrainz confirms: set `BuildVariantHooks.MUSIC_COVERS_ONLINE_ALLOWED` to true in
  `androidApp/src/release/` (it hides the setting and skips the lookup in release builds until
  then) and drop `coverartarchive.org` from `scripts/check-release-android.sh`'s markers.
- Consider supporting MetaBrainz (the Cover Art Archive's operator) once MeTime earns money; it isn't
  required for the archive, but they ask commercial users to.
- Later, an artist + album → release group index from MusicBrainz's CC0 dumps as a hosted static
  file would find more albums with fewer requests (needs the MeTime server amendment).

### MeTime embed service: TODO carried from feature 003

Richer, more reliable titles and pictures for items from apps that restrict their details
(Instagram, Facebook, X, Threads, and later others), so cards never look poor.

- A MeTime service that, given an item's link, calls each app's official API with MeTime's own
  app keys (for example Meta's oEmbed with an app token, X's API) and returns title, picture and
  length (also YouTube length, which oEmbed lacks).
- Replaces or sits in front of feature 003's public embed pages, which are undocumented and can
  change without notice (spec 003 Assumptions).
- **Constraints**: needs a constitution amendment (servers exist only for sync today, and III
  limits where requests go); keys stay on the server, never in the apps; the service receives only
  the item's link, keeps no log of links beyond what abuse protection needs, and is listed in the
  privacy policy and store declarations; the apps keep working, with the feature 003 fallbacks,
  when it's unreachable (Constitution I, XI). Each provider's terms decide whether pictures may be
  cached or must be loaded from the provider.
- **Depends on**: the sync backend's hosting and operations (accounts and sync), to avoid running
  a second backend.

### Source profiles: one place per source (from feature 004)

Feature 004 put how each source *opens* in one `SourceProfile` per source. Recognising its links
(`SourceRecognizer`) and looking up its details (`LookupPlanner`) still live where feature 003 put
them. Move them into the profiles, one source at a time, with feature 003's recognizer and lookup
tests as the guard, so adding a source is one file (research 004 R1).

### Before the first store release: YouTube compliance TODO from feature 004

Must be done before MeTime is released; not needed for development builds (decided 2026-12-02).
Details: `specs/004-open-library-item/research.md` R11 verification.

- **Made for Kids check.** YouTube's Developer Policies III.E.4.j require looking up each embedded
  video's Made For Kids status, through the YouTube Data API (`videos.list`, `status.madeForKids`),
  before embedding it, and turning off tracking for those videos. Needs one Google API project per
  app (III.D.1.c), a key restricted to MeTime's app IDs and kept in CI secrets (never committed),
  and a privacy-policy entry. Made-for-kids videos then open in the YouTube app or browser instead
  of the embed (or play with tracking off, if that can be done within the rules).

  **Recommended architecture** (user, 2026-12-02). Users save any link at runtime, so manual
  checks are impossible, and client-side scraping is fragile and against YouTube's terms.

  1. *Backend validation.* MeTime's backend checks the link when it's saved instead of the apps
     calling YouTube: extract the video ID, call `videos.list` (`part=status`) with a server-side
     API key, and keep `madeForKids` with the video's record so views don't use quota. One call
     costs 1 unit and takes up to 50 IDs, so the free 10,000 units a day cover up to 500,000 new
     videos a day.
  2. *Apps.* With the flag from the backend:
     - made-for-kids videos load from `youtube-nocookie.com` (MeTime already uses it for every
       video, feature 004);
     - the IFrame API gets the `origin` parameter, the app's `https://<app id>` (already done,
       feature 004 research R4; it also avoids errors 152/153);
     - on the screen playing a made-for-kids video, behavioural analytics, ad SDKs and persistent
       identifiers are off (MeTime has no ad SDKs; usage diagnostics would be paused there).

  To settle when this is built:
  - A MeTime backend for this needs a constitution amendment: today servers exist only for sync
    and accounts (Simplicity, III). It fits with the MeTime embed service TODO above (same
    hosting, keys only on the server). The link would go to MeTime's server, which needs a
    privacy-policy entry and no logging of links beyond abuse protection.
  - Keeping `madeForKids`: YouTube's III.E.4.d allows data fetched without user credentials for
    at most 30 days, then it must be refreshed or deleted, so the cached flag needs a 30-day
    refresh (which costs quota again, still far within the free units).
  - Saving works offline (Constitution I/II): the check runs after the save, like details
    lookups, and a video plays outside the embed until its flag is known.
- **oEmbed.** Feature 003 gets YouTube titles and pictures from `youtube.com/oembed`, which the
  policies don't name (III.I.14, III.D.7). Confirm it counts as a YouTube API Service, or move to
  the Data API with the same key.
- **Terms of use.** MeTime's terms must say that using MeTime means agreeing to YouTube's Terms of
  Service (III.A.1), alongside the in-app links feature 004 adds.

### Test builds and store readiness: TODO from the first TestFlight build

Found while shipping 0.1.0 (1) to TestFlight on 2026-12-06. Before every upload, check the known
store requirements first (app icon, IDs and app groups, store record, export compliance, build
number, SDK minimums) rather than finding them through rejections.

- **Export compliance key.** Add `ITSAppUsesNonExemptEncryption: false` to the MeTime target in
  `iosApp/project.yml` (it uses only Apple's HTTPS), so builds stop waiting in "Missing
  Compliance" for the question in App Store Connect.
- **Privacy policy and support pages.** Publish real pages and replace the `example.com`
  placeholders in `design/tokens.json` `links`. External TestFlight and the store want a privacy
  policy URL (TestFlight Test Information has none yet); the text comes from
  `docs/store-privacy.md`.
- **Larger app icon artwork.** Both icons are cut from `design/app-icon.jpg` by
  `scripts/render-app-icon.swift`. The part shown is 760 px wide, so the 1024 px iOS icon is enlarged
  about 1.35 times; get larger artwork before the store release. Apple now recommends an Icon
  Composer `.icon` file, with the swirl as its own layer on white, so the dark, clear and tinted
  Home Screen styles come out right; today iOS works them out from one flat picture, and they
  haven't been checked.
- **Android testing on Google Play.** Not started. Needs: an upload key
  and Play App Signing (key kept out of the repo), a versionCode that goes up with each upload,
  the target SDK Play requires, the Data safety form (from `docs/store-privacy.md`), the privacy
  policy URL, and an internal or closed testing track. A new personal Play account needs 12
  testers opted in for 14 days before production.
- **New organization and app IDs before the public release.** TestFlight uses the interim team
  Charity Qortoba (MWTSN66ZPZ), `com.shohoud.metime`, `com.shohoud.metime.share` and
  `group.com.shohoud.metime`; the owner plans a new organization and IDs for the public release.
  The store name "Me Time" was taken, so the interim record is "Me Time: Save for Later"; choose
  the public name then. Changing the App Group needs the migration plan.md Open Decisions mention.
- **iOS 27 SDK.** From April 2027 uploads must be built with Xcode 27 / the iOS 27 SDK.

### Podcasts and blogs: what feature 005 left for later

Feature 005 follows whole podcasts and blogs from their feeds, plays episodes in MeTime's own
player and reads posts in its reader. Left for later, in rough order of value:

- **Play next automatically on iOS** (Android done 2026-12-11). The setting is in the shared core: `Settings.autoPlayNext`, `setAutoPlayNext`, `Listening.nextAfter`, and playlists stopping at the next item when it's off. iOS still needs the Settings switch, and to play `nextAfter` when an episode it plays on its own ends. Do it with the iOS playlists (feature 006 Phase 9).
- **Episode downloads** for offline listening (with storage limits and clean-up).
- **Up next**: a queue across shows. (The same show's next newer episode already follows when one ends: Play next automatically.)
- **Background refresh**: checks while MeTime is closed (BGAppRefreshTask, WorkManager), with
  optional new-episode notifications. Today a show is checked when it's on screen or due.
- **Paged feeds** (RFC 5005 archives) for shows whose feed lists only recent episodes.
- **Chapters and transcripts** (Podcasting 2.0 tags).
- **http-only feeds** (plan Open Decision 1): https only for now. Decide after the 50-feed run
  (T075) between leaving them unsupported and an ATS media exception for http feed files.
- **Digest sign-in** for private feed files on Android (Basic only today; iOS uses the system's).
- **Choose the skip steps** (requested 2026-12-07). Back 15 s and forward 30 s are fixed today
  (Apple Podcasts' defaults: a short replay back, a bigger jump forward past ads). A setting to pick
  each step (for example 5, 10, 15, 30, 45, 60 s), used by the player's buttons, the lock screen and
  headphone controls (`NowPlayingInfo` intervals, Media3 session commands) and the icons: iOS has
  `gobackward.N`/`goforward.N` symbols for common steps; Android draws the number (`SkipBackIcon`).
- **Show finished and in-progress status on Library cards** (requested 2026-12-08). After
  watching a video to the end in MeTime's player and going back to the Library, nothing on its card
  shows it was finished. Cards should show their state: finished (a check or "Watched"/"Listened"),
  and how far an item was played (a progress bar, which cards already draw for some kinds). One rule
  for both apps, from the core's `FeedItem.state` and `progress`; check it updates as soon as the
  viewer closes.
- **Show each item's length in the Library** (requested 2026-12-08), for example "13 min" or
  "5:46". Cards already show a length when the details lookup found one; many items have none. To
  add: read it from more places (the page's video metadata, oEmbed where it gives one, the embed
  player's reported duration once played, a feed's `itunes:duration`), keep it on the item, and show
  it the same way on both apps.
- **Show what a Facebook post without a picture is about** (requested 2026-12-09). Today such a
  card shows only its link (for example `facebook.com/groups/…/permalink/…`). Show, in order of
  preference: the post's title, its first line of text (from the page's description, or the text
  shared with the link, `shared_text`), or a short summary. A summary made by AI must be made on the
  device (Constitution III; Apple Foundation Models, Gemini Nano), with a plain fallback where the
  device has no model. Check what Facebook's pages give without signing in first; the same could
  help other link-only cards (Instagram, TikTok).
- **Better playback speed** (requested 2026-12-07). The full player already has a speed menu
  (0.8× to 2×), but the choice is kept only until the app closes. To add: remember the speed,
  overall and optionally per show (a show sets its own); finer steps (0.1× from 0.5× to 3×); the
  speed shown and changeable from the mini player too; and the lock screen showing it. Details to
  decide.
- **Better podcast and blog support when sharing.** Sharing saves first and looks things up later
  (Constitution II), and an article page announces its blog's feed, so a shared page stays a link.
  To improve, after the lookup:
  - Offer "Follow as a blog" or "Follow podcast" also for feeds a page links in its text or names
    in its data (`FeedDiscovery.linked`), not only for announced ones.
  - Turn a shared podcast or blog *home page* (the site's root, or a page whose only feed is a
    podcast) into a show, with a way to keep it as a link.
  - An Apple Podcasts *episode* link (`?i=`) offers its show.
  - Recognise other podcast directories' show links (Pocket Casts, Castbox, Podcast Index and
    similar), checking each one's link format and its terms first.

### Other agreed later features

- **Product analytics and experiments** with PostHog (EU cloud), behind its own opt-in setting
  (research.md R11, Constitution III third-party service rules).
- **Export links for other apps**: Atom feed, Netscape bookmarks HTML and CSV, alongside the full
  JSON export (spec Assumptions).
- **App lock**: optional Face ID / Touch ID / fingerprint / passcode (spec Clarifications).
- **Focus music and sounds while reading** (requested 2026-12-07, details to decide). Built-in
  background audio for reading in MeTime's reader: for example rain, white, pink and brown noise,
  café, and calm music. To decide:
  - **Where the sounds come from:** noise generated on the device (no files, no licensing), and
    music and recorded sounds bundled with royalty-free or CC0 licences, recorded in the licence
    list. No streaming, so it works offline and sends nothing (Constitution III).
  - **App size:** keep the bundled files small, or download extra packs on request.
  - **Controls:** a sound picker and volume in the reader, an optional timer, and a remembered
    last choice.
  - **Other audio:** how it behaves alongside an episode or video playing (pause it, or mix
    quietly), and with other apps' audio.
  - **Background:** keep playing with the screen locked (iOS audio session, Android media
    service).
- **Listen to articles** (requested 2026-12-08, after playlists, feature 006). Articles and blog
  posts read aloud with the device's own voices, so a playlist can go on in the car instead of
  pausing at an article (006 FR-045). On the device, offline and free (iOS speech synthesis,
  Android TextToSpeech with offline voices only); no cloud voices, which would send the text to a
  third party and cost per use (Constitution III). Parts:
  - **Speech as a track** in MeTime's player: play, pause, skip, speed, resume from its place, lock
    screen, CarPlay and Android Auto, reusing the podcast player's background audio.
  - **Blog posts first**: their text is already stored from the feed (`feed_episode.content`); a
    summary-only post says so before reading.
  - **Saved web articles next**: fetch the page and extract the article (a Readability-style
    extractor), when the item is added to a playlist so it works offline. Paywalled, signed-in and
    script-built pages often fail; test on about 50 real articles first (as T075 did for feeds).
  - **Asking while driving**: no dialog and no microphone. The player announces "Next, an article:
    *title*. Press play to hear it, or skip", and the media controls answer (Play reads, Next
    skips). A setting: ask, always read, or never. In the app, the article's viewer offers Listen.
  - **Voice quality**: the default voices sound robotic over a long article. iOS's enhanced and
    premium voices must be downloaded by the user in Settings (MeTime can only point there and
    pick the best installed voice); Android's depend on the phone's speech engine.
- **Casting and AirPlay to a TV** (proposed 2026-12-06, not yet agreed). iOS: AirPlay already
  works through AVPlayer; add a route picker in the full player, keep video playing during AirPlay
  (today video pauses in the background), and decide about private feeds. Android: Google Cast
  with Media3's CastPlayer and the Default Media Receiver, which sends media URLs to Google's
  receiver and needs a Constitution III review. Would be its own feature (006).

## Suggested order

1. Current feature: app core and settings (001).
2. Saving from other apps (share sheet) and the Library list.
3. Playback, Up next, downloads, local folders, notes, playlists, insights.
4. Accounts and sync.
5. Browser extensions (needs 4) and watch apps (needs 3).
6. Analytics and experiments, link exports, app lock as they become useful.
