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

### Other agreed later features

- **Product analytics and experiments** with PostHog (EU cloud), behind its own opt-in setting
  (research.md R11, Constitution III third-party service rules).
- **Export links for other apps**: Atom feed, Netscape bookmarks HTML and CSV, alongside the full
  JSON export (spec Assumptions).
- **App lock**: optional Face ID / Touch ID / fingerprint / passcode (spec Clarifications).

## Suggested order

1. Current feature: app core and settings (001).
2. Saving from other apps (share sheet) and the Library list.
3. Playback, Up next, downloads, local folders, notes, playlists, insights.
4. Accounts and sync.
5. Browser extensions (needs 4) and watch apps (needs 3).
6. Analytics and experiments, link exports, app lock as they become useful.
