# Research: Open items from the Library

**Feature**: [spec.md](./spec.md) | **Plan**: [plan.md](./plan.md) | **Date**: 2026-12-01

Each entry: the decision, why, and what else was considered. R1 is the design the user asked for
("adding support for new apps easily without changing existing behavior"); the rest follow from
the spec.

## R1. One source profile per app, in the shared core

**Decision**: Everything MeTime knows about how to *open* an item from a given source lives in one
`SourceProfile` object in `shared/…/core/open/sources/`, registered in one list
(`SourceProfiles.all`). A profile answers three questions:

1. **Which viewer?** `viewerFor(item) → ViewerPlan`: the in-app browser, or an embedded viewer
   described as data (`EmbedPage`: the HTML the core builds, the hosts it may load, the player
   protocol it speaks, and the aspect ratio).
2. **Which app?** `app: ExternalApp?`: display name, the iOS URL scheme used only to check it's
   installed, the Android package name, and how to turn the item's address into the address that
   app opens (for example adding `t=` for YouTube).
3. **How does its player talk?** `protocol: PlayerProtocol?`: turns the embedded page's messages
   into MeTime's playback events (ready, playing, paused, position, ended, error with a kind).

Both apps have exactly **two generic viewers**, which never mention a source by name:

- `InAppBrowser`: the platform's own in-app browser (R2), showing "Open in <app>" for whatever
  `ExternalApp` the plan carries (R3).
- `EmbedViewer`: a web view that loads the `EmbedPage` the core built, enforces its host
  allow-list, forwards its messages to the core, and shows the fallbacks the plan lists.

So adding an app is:

| To add… | Change |
|---------|--------|
| "Open in <app>" for a source that opens in the in-app browser (e.g. Pinterest) | One profile with an `ExternalApp`; its scheme in `Info.plist` and its package in the manifest's `<queries>` (a test fails until both are there, R10); its name string |
| An embedded viewer for a source with a public embed (e.g. Vimeo, TikTok's embed) | One profile with an `EmbedPage` builder and a `PlayerProtocol`, plus fixtures; no app code |
| A source needing a native player (e.g. downloaded media, local files) | A new `ViewerPlan` case and a third viewer on each app; the existing viewers are untouched |

Existing behavior is protected by the profile table test (R10): every source's plan for a set of
sample items is pinned, so a new profile can't silently change another's.

**Rationale**: Per-source rules (Constitution IV) are written once and tested once in the core.
The apps stay small and source-agnostic, so a new source doesn't need two app releases' worth of
UI code. Describing embeds as data (rather than a viewer class per source) is what makes the
second row of the table core-only.

**Alternatives considered**:

- *A viewer screen per source on each app* (YouTubeScreen, FacebookScreen): simplest for three
  sources, but every new source then costs two new screens and per-platform drift.
- *Moving recognition (feature 003's `SourceRecognizer`) and details lookup into the profile now*:
  the natural end state (one file per source for everything), but it rewrites tested feature 003
  code with no user-visible gain in this feature. The profile is keyed by the same source key, so
  recognition and lookup can move into it later, one source at a time, with feature 003's tests as
  the guard. Recorded in `docs/roadmap.md`.
- *A config file (JSON) of sources*: can't express URL rewriting, embed building or protocol
  parsing without becoming a small language; Kotlin objects are checked by the compiler.

## R2. In-app browser: SFSafariViewController and Custom Tabs

**Decision**:

- **iOS**: `SFSafariViewController`, presented full screen. "Open in <app>" and "Open in browser"
  are custom `UIActivity` items returned from
  `safariViewController(_:activityItemsFor:title:)`, which receives the page currently shown, so
  "Open in browser" hands over the current page (scenario 1.2) through `UIApplication.open`,
  which goes to the user's default browser, except for a link an installed app claims as a
  universal link: iOS hands that to the app and offers no way to force a browser. So on the
  source's own site, when its app is installed, MeTime leaves "Open in browser" out and the
  viewer's own toolbar button (which opens Safari) is the way to a browser (a platform limit,
  batch 2 review). Close is `safariViewControllerDidFinish`; any dismissal closes the session.
- **Android**: Custom Tabs (`androidx.browser`). The default browser's custom tab already has
  "Open in <browser>" in its menu; MeTime adds "Open in <app>" with `addMenuItem`, whose
  `PendingIntent` goes to a small non-exported trampoline activity that starts the app (R3) and
  finishes. The tab launches at once with a pending `CustomTabsSession`, attached when the
  browser's service connects, to get `TAB_SHOWN`/`TAB_HIDDEN` events for time spent; locking the
  screen always stops the clock, and without those events unlocking starts it again. The browser
  is the default one if it supports Custom Tabs, else any installed one that does. If no browser supports Custom Tabs, the page goes to the default browser directly (a
  documented platform limit; nothing in-app is possible without building a browser).

Both keep the page's script entirely outside MeTime's process (iOS) or in the browser's process
(Android), and both keep sign-ins away from MeTime (FR-032, edge case "Sign-ins"). On iOS,
`SFSafariViewController` keeps its cookies for MeTime across openings (not shared with Safari), so
a Facebook sign-in stays (scenario 3.4); on Android, Custom Tabs share the browser's sign-ins.

**Time spent (estimated)**: iOS: from presentation to `didFinish`, minus time the scene was not
active. Android: the sum of `TAB_SHOWN`→`TAB_HIDDEN` intervals; without a callback (a browser
that doesn't send them), from launch until MeTime's activity resumes. The apps report shown and
hidden moments; the core does the sums (R6).

**Alternatives considered**: a `WKWebView`/`WebView` browser of MeTime's own: full control over
buttons, but it would run arbitrary sites' script in MeTime's process, lose the platform's privacy
and reader features (FR-011), and can't share sign-ins. Rejected.

## R3. "Open in <app>"

**Decision**:

- **Is it installed?** iOS: `canOpenURL` with the profile's probe scheme (`instagram://`,
  `snssdk1233://` for TikTok, `twitter://`, `barcelona://` for Threads, `spotify://`,
  `youtube://`, `fb://`), each listed in `LSApplicationQueriesSchemes` (Apple allows 50). Android:
  `<queries>` lists each profile's package; installed = `getPackageInfo` succeeds.
- **Opening**: iOS: `UIApplication.open(url, options: [.universalLinksOnly: true])` with the
  item's own https address (so the exact post opens); if that reports false, the option is
  reported as failed (never falls back to a browser silently). Android:
  `Intent(ACTION_VIEW, itemUrl).setPackage(pkg)`; `ActivityNotFoundException` → a message.
- The probe only decides whether to *show* the option; nothing about the result is stored or
  logged beyond "installed check ran".

**Rationale**: universal links / app links with the https address open the same item, which
custom schemes often can't (FR-012). Probing schemes is the only supported install check on iOS.

**Alternatives considered**: always showing "Open in <app>" and falling back to the site:
contradicts FR-012 (not offered when not installed) and scenario 1.11.

## R4. YouTube embedded player

**Decision**: The core builds a small HTML page that loads YouTube's IFrame Player API
(`https://www.youtube.com/iframe_api`) with the player on `www.youtube-nocookie.com`
(privacy-enhanced mode, FR-020), `playsinline=1`, `start=<seconds>`, `rel=0`, and relays player
events to the app as JSON messages (contracts/embed-bridge.md). The page asks the player for its
time every 2 seconds while playing and posts `position`; the core saves progress at most every 10
seconds and at pause, hide and close (FR-022).

- **iOS**: `WKWebView` with the default `WKWebsiteDataStore`, so YouTube's cookies are left as
  YouTube sets them (R11; cleared by Erase), `allowsInlineMediaPlayback`, `allowsPictureInPictureMediaPlayback = false`, no
  background audio session (FR-024), one `WKScriptMessageHandler` named `metime`.
- **Android**: `WebView` with `androidx.webkit`'s `addWebMessageListener` restricted to the
  page's own origin (not `addJavascriptInterface`, which every frame could call), file and
  content access off, cookies and third-party cookies accepted for this view (R11; cleared by
  Erase), `onPause()` and a `pause` command when the app
  leaves the foreground. Full screen through `WebChromeClient.onShowCustomView`.

**YouTube's embedding requirements** (checked 2026-12-01 against YouTube API Services'
[Required Minimum Functionality](https://developers.google.com/youtube/terms/required-minimum-functionality),
[Developer Policies guide](https://developers.google.com/youtube/terms/developer-policies-guide) and
[player parameters](https://developers.google.com/youtube/player_parameters)):

- **App identification** (section "API Client Identity and Credentials", added July 2025): embedded
  players, including the IFrame Player API, must identify the app through the HTTP `Referer`. For
  a mobile app with the player in a local HTML page, setting the base URL sets it (the page names
  iOS `loadHTMLString:baseURL:` and Android `loadDataWithBaseURL`). The value is a fully qualified
  https URL whose host is the app ID, lowercased, without version: `https://<bundle id>` on iOS,
  `https://<application id>` on Android. MeTime reads the ID at run time (`Bundle.main`,
  `context.packageName`), so debug and release builds each identify themselves. The page also sets
  the player's `origin` parameter to the same value (the parameters page says IFrame API users
  should always set it). Referrer-Policy stays `strict-origin-when-cross-origin`, as YouTube
  recommends. This names the app, never the user or the install (FR-051 as amended). The
  documentation says only that non-compliance "might result in reduced functionality"; developer
  reports since late 2025 show the player failing with error 153 when the referrer is missing, and
  some reports of the error returning in 2026 even with it set, so the quickstart checks this on
  devices and the viewer treats 152/153 like any can't-play error (fallbacks).
- **Nothing over the player**: no overlays, frames or other elements in front of any part of the
  player or its controls. MeTime's bar (Mark as finished, Open in YouTube, Open in browser, close)
  sits outside the player's area, never on top of it.
- **No changes to the player** beyond the documented API, no touch handlers on the player that act
  for the user, and no blocking of links the player shows: a tapped YouTube link (logo, title)
  opens in the YouTube app when installed, otherwise the device's browser (R11).
- **Size**: the player's viewport is at least 200 × 200 px (16:9 players at least 480 × 270
  recommended); controls must fit without shrinking it. The viewer fits the player to the screen:
  the page's shape, as wide as possible but at most 3/4 of the screen's height (so more than half
  is visible when it starts, Shorts and landscape included), and never under 200 × 200.
- **Autoplay**: allowed once the player is visible (more than half on screen); only one playing
  player per screen. The viewer starts playback after the player is on screen.
- **No background play** (Developer Policies): playback stops when the app is closed or minimised
  (FR-024). Picture in picture isn't addressed by the documents; it stays off, as the spec says,
  because it continues playback outside the app.
- **No nested iframes to hide the source** (January 2025 revision): the player is the IFrame API's
  single iframe inside MeTime's page, which is the documented setup.
- `playsinline=1` with `allowsInlineMediaPlayback` on iOS; `rel=0` only limits related videos to
  the same channel (they can't be turned off); `start` seeks to the nearest keyframe, up to about
  2 s early, well inside SC-004's 5 s. `youtube-nocookie.com` isn't mentioned by these documents;
  it remains YouTube's privacy-enhanced embed host (FR-020).

**Ended, live, length**: `ENDED` → finished (FR-023). A duration of 0 from the player means a live
stream: no resume, no progress saved. A reported duration different from the saved one updates
`duration_seconds` (edge case).

**Shorts**: the profile sets a 9:16 aspect ratio for `/shorts/` addresses, 16:9 otherwise.

**Alternatives considered**: `youtube-ios-player-helper` / `android-youtube-player` libraries:
wrappers around the same IFrame API, adding a dependency for little; the official Android Player
API is retired. Loading `youtube-nocookie.com/embed/<id>` directly as the top page: no access to
player events, so no progress (US2).

## R5. Facebook embedded post

**Decision**: The core builds a page that embeds Facebook's public plugin endpoints in an iframe:
`https://www.facebook.com/plugins/post.php?href=<item url>&show_text=true` for posts and
`…/plugins/video.php?href=<item url>` for videos and reels, with no app id and no sign-in (FR-030).
The viewer's web view keeps no cookies (non-persistent store on iOS; cookies off on Android), so
the embed always shows the public view.

**Can't show it** (revised in batch 4): the plugin is on Facebook's origin and, without Facebook's
SDK (which needs an app ID, ruled out by FR-030), sends MeTime's page nothing, so MeTime can't tell
a public post from one Facebook won't show. So there's no guessing: the page reports `ready` when the
plugin frame loads and `error` only when it doesn't load within 8 seconds (or the device is
offline). The viewer **always** shows, below the post, "Can't see the post? … Open it in MeTime's
browser, where you can sign in" with that button first, and "Open in Facebook" and "Open in
browser" among its controls (scenario 3.3, FR-032). No plugin fixtures are needed.

**Links inside the post** (FR-031): the web view allows navigation only to the page itself and the
plugin's hosts within the iframe; any other navigation (a tap on a link, the Facebook logo) is
cancelled and handed to the in-app browser.

**Alternatives considered**: Facebook's oEmbed (needs an app access token, which FR-030 rules
out); loading the post's page directly (signs-in wall, full site, the feed the spec avoids).

## R6. Viewing sessions: time, state and progress in the core

**Decision**: `ItemOpener.open(itemId)` returns a `ViewingSession` that owns everything about one
opening until it closes. The app reports only facts: `shown(at)`, `hidden(at)` (app to
background, screen locked, custom tab hidden), `playerMessage(json)` and `close(at)`. The core:

- records `opened` at once, in the same call that returns the plan (FR-004);
- sums visible time (only shown intervals count; edge case "Very long viewing");
- on close: `time_spent` of the visible time if ≥ 2 s, `is_estimated` = 1 for every viewer; never
  computed from player events (FR-004, SC-007, R11);
- moves a page or post from unplayed to in progress when one opening's visible time reaches 10 s
  (FR-042), checked at hide and close;
- for players, saves progress at most every 10 s, at pause, hide and close (FR-022), marks
  finished on `ended` (FR-023), puts a finished item back to in progress when it's played again
  (FR-021, FR-023);
- refuses a second session for an item while one is open (edge case "Opening twice quickly"); the
  app shows the existing viewer;
- writes nothing after close, and nothing for an item deleted while open (edge case).

Writes run on the library dispatcher, each through `Validation` (invariant 4), using the same
storage-failure handling as `LibraryItems`.

**Rationale**: the rules are the spec's, identical on both platforms (Constitution IV), and
testable with a test clock and no device. The apps can't get them wrong because they don't decide
them.

## R7. Mark as finished / not finished

**Decision**: `LibraryItems.markFinished(id)` sets `finished`, records a `finished` event.
`markNotFinished(id)` sets `in_progress` when `progress_seconds > 0` or the item has a
`time_spent` event of at least 10 s, otherwise `unplayed`; records nothing (FR-040). Both are on
the card's menu (Android long press, iOS context menu) next to Delete, as screen-reader actions,
and in the embed viewer's bar (FR-040, FR-041).

## R8. Opening only web addresses

**Decision**: `ItemOpener` parses the stored URL with the existing `LinkNormalizer.parse` and
refuses anything but `http`/`https` with a host and no credentials, returning
`NotOpenable(NOT_A_WEB_ADDRESS)` (FR-003). Embed builders validate the id they put in the page
(YouTube id regex from feature 003; Facebook address percent-encoded as one query value), and
every value placed in HTML or JS is escaped by one helper with hostile-input tests.

## R9. Privacy: nothing loads until opened

**Decision**: No viewer, web view or custom-tab warm-up exists before the user opens an item:
Android's `CustomTabsClient.warmup` and `mayLaunchUrl` are **not** used (FR-050). Viewers stop
loading when closed (web view destroyed, `about:blank` first). The no-network tests gain a case:
browse the Library with YouTube and Facebook items → no request to any YouTube or Facebook host;
open one → only that source's embed hosts. Logs carry only the viewer kind, outcome and error kind
(FR-053, invariant 9).

**Android System WebView** (batch 3 review): `android.webkit.WebView.MetricsOptOut` is set, so
WebView sends no usage metrics about MeTime's web views to Google. Safe Browsing stays on (the
default): it checks pages the user opens against known dangerous sites to protect them; it's the
platform's own protection, like the in-app browser's, and is listed in the privacy policy.

## R10. Tests that keep sources honest

**Decision**:

- **Profile table test** (core): for each sample item (a fixture list covering every source and
  address shape from feature 003's recognizer tests), the expected plan is pinned. Adding a
  profile adds rows; changing an existing row is a visible diff.
- **Declarations test**: an Android unit test reads the merged manifest's `<queries>` and an iOS
  unit test reads `Info.plist`'s `LSApplicationQueriesSchemes`; each checks every
  `ExternalApp` in `SourceProfiles.all` is declared (the core exposes the list).
- **Bridge tests**: the core parses recorded message sequences (fixtures) for YouTube and Facebook
  and hostile ones (huge, nested, wrong types, unknown events).
- **App tests**: the embed viewers are tested against a local fake player page that speaks the
  same protocol (no live YouTube or Facebook in tests, Constitution IX).

## R11. YouTube compliance (the user's rule: never break YouTube's embedding rules)

**Sources** (read 2026-12-01): [Required Minimum Functionality](https://developers.google.com/youtube/terms/required-minimum-functionality),
[Developer Policies](https://developers.google.com/youtube/terms/developer-policies),
[Developer Policies guide](https://developers.google.com/youtube/terms/developer-policies-guide),
[API Services Terms of Service](https://developers.google.com/youtube/terms/api-services-terms-of-service),
[player parameters](https://developers.google.com/youtube/player_parameters). Using the IFrame
Player API makes MeTime an "API Client" bound by all of them; there is no embed-only exemption.
Parts of the long Developer Policies page were read only in summary; those are marked *verify* and
are checked against the live page before User Story 2 ships (task list).

| Rule | Decision in MeTime |
|------|--------------------|
| Identify the app via `Referer` (RMF) | Base URL and `origin` = `https://<app id>` (R4) |
| No overlays in front of the player (RMF) | MeTime's bar sits outside the player; no first-use notice, toast or menu drawn over it |
| Don't modify, add to or block standard playback; don't block links (guide) | Only documented IFrame API calls (`playVideo`, `pauseVideo`, `seekTo` via `start`, `getCurrentTime`, `getDuration`); no injected CSS or script into the player; no player parameters beyond `playsinline`, `start`, `rel`, `enablejsapi`, `origin` |
| (iOS pausing) | Leaving the foreground or opening MeTime's browser over the viewer also calls WebKit's `pauseAllMediaPlayback`, the same as the system interrupting playback; it doesn't touch the player's API or controls (batch 4 review) |
| Links open in the YouTube app when available, otherwise the system browser (guide) | Navigation the player starts (top-level or new window) goes to the YouTube app if installed, otherwise the device's default browser, **not** the in-app browser |
| Don't block, modify or replace ads (guide) | No content blocking; the page's CSP governs only MeTime's own page (`script-src` and `frame-src` allow YouTube's hosts) and never the player's frame; the navigation delegate filters main-frame navigations only, never subframes or subresources |
| Don't interfere with playback context, including cookies (guide) | The YouTube viewer uses the platform's default web data store with cookies allowed (iOS `WKWebsiteDataStore.default()`; Android cookies and third-party cookies accepted for that view); no `no-referrer` policy. Erase clears this web data. Privacy-enhanced `youtube-nocookie.com` stays, as YouTube offers it |
| Autoplay only when the player is visible, more than half on screen, one at a time (RMF) | Playback starts only after the viewer is fully presented; one viewer at a time; returning from the background doesn't auto-resume |
| Minimum 200 × 200 viewport, controls fit (RMF) | The player fits the screen (at most 3/4 of its height) and is never under 200 × 200; tests check its size and that it fits |
| No background play (guide) | Pause on background or lock (FR-024); PiP off |
| No downloading or separating audio (guide) | Not done; nothing of the stream is stored |
| Only metrics available from the API; no derived metrics or estimated watch time (guide) | Time spent is MeTime's own viewer-on-screen time, marked estimated, never computed from player events (FR-004 as amended); nothing about YouTube videos is shown as a YouTube metric |
| Don't store API Data beyond what's allowed; refresh or delete after 30 days (*verify*) | The player-reported duration and position are kept with a `youtube.playerDataAt` time in the item's `metadata`; values older than 30 days are cleared (progress bar goes, the item stays in progress) unless the verification shows the rule doesn't cover them |
| Video title and thumbnail visible and unmodified (guide) | Titles and pictures from oEmbed are shown as given (only truncated with an ellipsis to fit); the player shows its own title |
| "Open in YouTube" must be clearly a YouTube action; attribution per Branding Guidelines (Developer Policies III.C.2, ToS §10) | Labelled "Open in YouTube" with YouTube's icon as the Branding Guidelines allow (*verify*), apart from MeTime's own actions |
| Link YouTube's Terms; privacy policy mentions YouTube API Services and links Google's Privacy Policy; users agree before access (Developer Policies III.A.1–2) | One-time notice before the first video plays (outside the player), with both links and Continue; acceptance time stored in setting `youtube.notice_accepted_at`; both links always in Settings › Privacy; privacy policy updated |
| Made for Kids status of each embedded video (*verify*) | If confirmed as required for embed-only clients, User Story 2 waits for a decision, since checking it needs the Data API and an API key |
| API project / credentials for the embedded player (*verify*) | If required, one API project per platform (the owner creates them; keys from CI secrets, never committed) |
| EU User Consent Policy (ToS §9.2) | The one-time notice links Google's Privacy Policy; whether a fuller consent flow is needed in the EU is part of the verification |
| Must be remotely updatable (Developer Policies III.B.1) | The IFrame API is loaded from YouTube at run time; nothing of it is bundled |

**Why time on screen and not play time**: the guide forbids derived metrics and estimated watch
time built from API data. Time on screen is MeTime's own measurement of its own screen, the same
for every viewer, and is marked as estimated (Constitution VI).

### R11 verification (T037, 2026-12-01)

Read in full: [Developer Policies](https://developers.google.com/youtube/terms/developer-policies),
[Branding Guidelines](https://developers.google.com/youtube/terms/branding-guidelines),
[Revision History](https://developers.google.com/youtube/terms/revision-history) (latest entry
June 1, 2026), [Required Minimum Functionality](https://developers.google.com/youtube/terms/required-minimum-functionality)
and the [Made For Kids guide](https://developers.google.com/youtube/data/guides/made_for_kids_status).

| *Verify* row | What the text says | Outcome |
|---|---|---|
| Made for Kids | III.E.4.j: "API Clients must look up the Made For Kids status of each YouTube video that it embeds … by following the instructions in this guide"; for those videos "turn off tracking" and comply with COPPA/GDPR. No carve-out for player-only clients. The guide's only method is the **YouTube Data API** `videos.list` (`status.madeForKids`) in an API project (Revision History, Oct 15, 2020: check "using YouTube Data API Service before embedding"). | **Release TODO, not this build** (decided 2026-12-02): US2 embeds without the check during development; the Data API check is done before the first store release (`docs/roadmap.md`). |
| API project / credentials | III.D.1: some services need API credentials; III.D.1.c "exactly one (1) API Project for that API Client"; III.D.2: the IFrame Player API "does not require authorization"; III.D.1.d.4: credentials must not be shared or published. | Needed only through Made for Kids; a key would ship in the app, restricted to the app's IDs, from CI secrets. |
| 30-day storage | III.E.4.d: Non-Authorized Data (no user credentials) may be kept "not longer than 30 calendar days", then deleted or refreshed. III.E.4.h(ii): no "new or derived data or metrics" from API Data. Whether a player-reported duration or the user's own position is "API Data" isn't stated. | Keep the 30-day expiry (T042, T047) for player-reported values; show progress only from the user's position against that duration, and clear both after 30 days. |
| EU consent | III.A.2.g: the privacy policy must disclose cookies placed on users' devices; "comply with all applicable laws". The EU User Consent Policy itself wasn't covered by these pages. | Disclose in the privacy policy (T064); RMF: autoplay off before interaction limits data shared. |
| "Open in YouTube" | III.C.2: actions on YouTube resources must be "clearly and unequivocally identifiable as a YouTube action, distinct and not mixed with" the app's own. Logo must not be altered or recoloured, must link to YouTube content, mustn't be the most prominent element. No required wording or minimum size in these pages. | Label "Open in YouTube"; YouTube icon unmodified; set apart from MeTime's own actions. |
| Notices | III.A.1: link YouTube's Terms **and** state in MeTime's own terms that users agree to them. III.A.2: users agree to a privacy policy before using the features; it says MeTime uses YouTube API Services and links Google's Privacy Policy. | The one-time notice (T053, T059) and Settings links (T054, T060) stand; MeTime's terms of use need the YouTube Terms sentence. |
| oEmbed (feature 003) | Not named. III.I.14 forbids "any technology other than YouTube API Services to access or retrieve API Data"; III.D.7 forbids undocumented APIs. | **Raised for feature 003**: YouTube titles and pictures come from oEmbed; whether that counts as a YouTube API Service is unclear. Release TODO in `docs/roadmap.md`. |
