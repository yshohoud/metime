<!--
Sync Impact Report (2.7.0, 2026-12-23)
- Changed: III. Privacy & User Data Ownership, "Album covers for local music". When no cover is
  found, the app MAY show the artist's photo instead, found by the artist's name; when that name
  matches no artist or several, it MAY also send up to three of the album's song titles to tell who
  the artist is (owner's decision, 2026-12-23). The photo's author and licence MUST be shown.
- MINOR: widens an exception with its own limits; nothing allowed before is now forbidden.
- Affected: spec 007 (FR-014a, FR-014b), research 007 R15, data-model 007,
  docs/REVIEW_INVARIANTS.md 7, docs/store-privacy.md, docs/roadmap.md.

Previous: 2.6.0, 2026-12-22
- Changed: III. Privacy & User Data Ownership, "Album covers for local music". A service whose
  published terms are unclear about paid apps MAY also be used once it confirms in writing that a
  paid app may use it this way (an email is enough, kept with the feature's research). Until then it
  MAY be used in development builds only, and that confirmation is a release blocker (owner's
  decision, 2026-12-22: the Cover Art Archive, whose images the Internet Archive hosts under terms
  that say "scholarship and research purposes only").
- MINOR: widens an exception with its own limits; nothing allowed before is now forbidden.
- Affected: spec 007 (FR-014a), research 007 R14, docs/roadmap.md (release blocker).

Previous: 2.5.0, 2026-12-21
- Changed: III. Privacy & User Data Ownership. New "Album covers for local music": for albums from
  the user's own folders, the app MAY look up a cover online, sending only the album's artist and
  album names from its tags, to public catalogue or cover-art services whose published terms allow
  use in a paid app without a separate agreement; once per album, no identifiers, a setting to turn
  it off (owner's decision, 2026-12-21). "Other companies' metadata services" stay excluded
  otherwise.
- MINOR: adds an exception with its own limits; nothing allowed before is now forbidden.
- Affected: spec 007 (cover requirements, FR-012), docs/REVIEW_INVARIANTS.md 7,
  docs/store-privacy.md, the no-network tests. Updated with the cover lookup change.

Previous: 2.4.0, 2026-12-04
- Changed: Platform & Data Constraints, Content model. The preference order stays MeTime's own
  order when it opens an item itself, but the user decides whether items open in their source app
  first: a setting ("Open items in their apps") does that when the source's app is installed, and
  it MAY be on by default (owner's decision, 2026-12-04).
- Changed: III. Privacy & User Data Ownership, "Content the user opens". Handing an item the user
  opened to its installed source app is the user's own use of that app, like the in-app browser:
  MeTime passes only the item's own address and nothing else.
- MINOR: widens what's allowed with its own limits; nothing allowed before is now forbidden.
- Affected: spec 004 (Context, FR-002, FR-055, User Stories 2–3, SC-002, SC-004),
  docs/REVIEW_INVARIANTS.md 8, docs/store-privacy.md (Opening items text). Updated in the same
  change.

Previous: 2.3.0, 2026-12-01
- Changed: III. Privacy & User Data Ownership, "Needed for app functionality". States plainly that
  the app sends only the data necessary for the function the user is using. Adds "Content the user
  opens": when the user opens an item to play or view it in MeTime, the app MAY send what the
  service hosting that content requires to play or show it (for example the app identification
  YouTube's embedded player requires, and the cookies that service sets in its own player), and
  nothing that identifies the user or the install. The "no cookies, no referrer" rule still applies
  to everything the app fetches on its own (pictures, details lookups).
- MINOR: widens an exception with its own limits; nothing allowed before is now forbidden.
- Affected: spec 004 (FR-026, FR-051, Assumptions), plan 004 (Constitution Check), research 004
  R11, docs/REVIEW_INVARIANTS.md 7 (and the new invariant 22 from feature 004, task T065),
  docs/store-privacy.md (task T064). Spec, plan and research 004 updated with this amendment.

Previous: 2.2.1, 2026-11-30
- Changed: Development Workflow, "Out-of-scope findings": recorded in `CLEANUP.md` (as CLAUDE.md
  already says) instead of GitHub issues. PATCH: aligns the rule with the practice in use.
- Affected: none beyond this file (CLAUDE.md and the review invariants already use CLEANUP.md).

Previous: 2.2.0, 2026-11-30
- Changed: III. Privacy & User Data Ownership, "Needed for app functionality". Requests MAY now
  also go to the source's own public addresses for the item (for example its public embed page or
  details service) and to the operating system's own services that fetch on the device (for
  example iOS link previews); details the sharing app hands over with a share MAY be used. The
  limits (no identifiers, only what's needed, disclosed, tested) are unchanged.
- Added: Platform & Data Constraints, User Experience, "Complete, rich items": use every allowed
  means before showing a placeholder; a poorer experience needs a stated reason in the spec.
- MINOR: widens an exception and adds guidance; nothing allowed before is now forbidden.
- Affected: spec 003 (FR-015, FR-017a, FR-019, SC-004, SC-007, Assumptions), plan 003, research
  R6–R7, contracts/details-lookup.md, docs/REVIEW_INVARIANTS.md 7 and 21, docs/store-privacy.md,
  docs/architecture.md (how-to), docs/roadmap.md (own embed service TODO). Updated with feature 003.

Previous: 2.1.0, 2026-11-29
- Changed: III. Privacy & User Data Ownership. New exception: data MAY leave the device when it is
  needed for app functionality the user is using (for example loading an item's picture from its
  own address), within the limits listed under "Needed for app functionality". MINOR: adds an
  exception with its own rules; nothing allowed before is now forbidden.
- Affected: spec 002 FR-018 and SC-005, plan 002 (Constitution Check, Complexity Tracking),
  docs/REVIEW_INVARIANTS.md 7 and 20, docs/store-privacy.md, docs/architecture.md (how-to),
  CLAUDE.md. Updated with feature 002.

Previous: 2.0.0, 2026-11-29
- Changed: III. Privacy & User Data Ownership. Crash reports and technical diagnostics are now on
  by default (opt-out in Settings); product analytics, experiments and everything else stay
  opt-in. MAJOR: redefines the consent rule.
- Affected: spec 001 FR-016, FR-024, SC-008 and User Story 3; research R11; docs/store-privacy.md;
  the default settings and the no-network tests on both platforms. Updated in the same change.
-->
# MeTime Constitution

## Core Principles

### I. Local-First, Account-Optional (NON-NEGOTIABLE)

- The on-device store MUST be the source of truth for a user's saved content and playlists.
- Every core feature (save, add local folders, browse, play/open, organize into playlists, edit,
  delete) MUST work with no account and no network connection. Content from local folders and
  downloads MUST play in the app while offline.
- Creating an account MUST be optional. Its only purpose is to sync across devices, and it MUST
  NOT be required to use the app.
- Sync MUST be additive and recoverable. A sync failure, sign-out or account deletion MUST NOT
  delete the copy on the device.
- Sync conflicts MUST be resolved by a documented, deterministic rule, and resolution MUST NOT
  silently drop a saved item.

Rationale: The README promises "Your content is stored on your device". Me time often happens
offline, and the app is only trustworthy if nothing a user saved disappears.

### II. Effortless, Lossless Capture

- Saving from another app MUST work through the platform share sheet (iOS Share Extension,
  Android share intent) in no more than two taps after the user taps `share`.
- The share flow MUST persist the shared payload (URL plus any shared text) locally *before* it
  fetches metadata or does anything over the network. If metadata enrichment fails, the item is
  still saved and enrichment is retried later.
- The share flow MUST confirm success or failure visibly. It MUST NOT block the user while it
  fetches metadata, and it MUST hand control back to the source app promptly (target: under one
  second to confirm on a mid-range device).
- Videos, podcast episodes and articles MUST all land in the same library. A shared item whose
  source is not recognized MUST still be saved as a generic link, never rejected.

Rationale: Capture is the moment that matters most. The user is mid-scroll in another app, and a
save that is slow, fiddly or lost breaks the product's core promise.

### III. Privacy & User Data Ownership

- The app MUST collect only the data needed to deliver features. Advertising SDKs, advertising
  identifiers (IDFA, Android Advertising ID) and cross-app tracking MUST NOT be used. Third-party
  crash reporting, analytics and experimentation services (for example Google Firebase
  Crashlytics, Analytics, Remote Config and A/B Testing, Sentry, PostHog or TelemetryDeck) MAY
  be used under the third-party service rules below.
- **Third-party service rules:**
  - **Each kind has its own setting:** each kind of collection (crash reports, diagnostics,
    product analytics, experiments) MUST have its own setting with a plain-language explanation
    that names the provider.
  - **Crash reports and technical diagnostics are on by default (opt-out):** crash reports and
    technical health data (handled errors, performance timings) MAY be sent by default, so
    problems can be found and fixed. The user MUST be able to turn each off in Settings, which
    MUST stop collection at once and delete anything queued; the explanation MUST be shown in
    Settings and in the privacy policy, and the store privacy declarations MUST list them.
  - **Consent first for everything else:** product analytics, experiments and any other kind of
    collection MUST be off by default, and the user MUST opt in after the explanation. Their SDK
    MAY be included in the app, but it MUST NOT collect, store for later sending, or send
    anything before consent.
  - **No automatic SDK start:** automatic collection and automatic initialization MUST be
    switched off (for Firebase: Analytics and Crashlytics collection flags off in the manifest
    and `Info.plist`, automatic screen reporting off). The app starts each SDK itself, only for
    the kinds that are on.
  - **No advertising use:** advertising features MUST be off: no Google Ads or other ad-network
    linking, no Google signals or ad personalization, no advertising IDs, no audience building
    for ads.
  - **What may be sent:** technical data (crashes, errors, performance timings) and app
    interaction events (for example "export used" or "Settings opened"), with a random
    per-install ID that is reset when the user opts out or erases their data. Content, titles,
    URLs, notes, local file names and paths, engagement history, insights and account
    identifiers MUST NOT be sent.
  - **Experiments and feature flags** MUST NOT change how user data is stored, synced or shared,
    and the app MUST behave correctly with safe defaults when collection is off or the service
    can't be reached.
  - **Provider terms and disclosure:** a provider is used only under its data-processing terms,
    with the data-sharing options that allow use beyond providing the service switched off where
    the provider offers them. Every provider and what it receives MUST be listed in the privacy
    policy and in the App Store and Google Play privacy declarations.
  - **Replaceable and testable:** each provider is reached through one adapter (Principle VIII),
    and automated tests MUST prove that nothing is sent with every collection setting turned off,
    and that nothing beyond crash reports, technical diagnostics and requests needed for app
    functionality is sent by default.
- Saved items, playlists and viewing state belong to the user. The app MUST let users export
  their library in an open format and delete it, including deleting the account and all
  server-side data.
- All data sent to sync services MUST be encrypted in transit (TLS). Credentials and tokens MUST
  be stored in the platform secure store (Keychain / Keystore).
- What someone saves for later, and how they spend time on it (engagement events, topics,
  insights), reveals personal interests. This data MUST NOT be shared, sold or used to profile
  users or target ads, and it MUST NOT leave the device except through the user's own sync, an
  explicit opt-in, or when needed for app functionality (below).
- **Needed for app functionality:** the app MUST send only the data necessary for the function the
  user is using, and nothing more. Within that limit it MAY send what a feature the user is using
  needs in order to work, without a separate setting (for example loading an item's picture, or its
  details, from the item's own address). A good user experience is a legitimate need: when a
  source restricts what its pages show, the app MAY use the other places listed here to get an
  item's title and picture. Such requests MUST:
  - send only what the feature needs, and only when the feature needs it (for example only for
    items on or near the screen, or once after a save), and only to:
    - the place the content comes from: the item's own address, or the source's own public
      addresses for that item (for example the source's public embed page or details service);
    - the operating system's own services that fetch on the user's behalf on the device (for
      example iOS link previews), given nothing but the item's address;
  - carry no identifiers: no cookies, no referrer, no install or account ID, nothing that links
    requests to the user or to each other (for an operating-system service, the app passes
    nothing but the item's address and uses no option that signs the request in), except as
    "Content the user opens" below allows;
  - never send content the user wrote or chose to keep private (notes, local file names and
    paths), and never be used for analytics, profiling or advertising;
  - be listed in the privacy policy (and in the store privacy declarations wherever they count as
    data collection), and be covered by the no-network tests (which check that only these
    requests are made).
  Details the sharing app hands over with a share (for example a preview picture or title) MAY be
  kept with the item; they arrive on the device and need no request.
- **Content the user opens:** when the user opens an item to play or view it in MeTime, the app MAY
  send what the service hosting that content requires to play or show it there, and nothing more.
  For example, YouTube's embedded player requires the app to identify itself (the app's ID as the
  referrer) and sets its own cookies in its player; the app sends that identification and leaves
  YouTube's cookies as YouTube sets them. Such requests MUST:
  - happen only after the user opens the item, and stop when its viewer closes (nothing preloaded
    or prefetched);
  - go only to the service hosting that content and the addresses its player or page loads;
  - add nothing that identifies the user or the install (an app identification names the app,
    never the user), and never carry content the user wrote, their library or their history;
  - follow that service's terms for embedding its content;
  - be listed in the privacy policy (with the service's own terms and privacy policy where they
    require it) and be covered by the no-network tests.
  Pages opened in the platform's own in-app browser are the user's browsing: its cookies and
  sign-ins belong to the user and the app never reads them. Likewise, handing an item the user
  opened to its source's own app installed on the device (Content model) is the user's own use of
  that app: the app passes only the item's own address, only when the user opens it, and nothing
  else (no notes, library or history); what the source's app does is under its own terms.
  This exception does not cover third-party analytics, crash or experiment services, other
  companies' preview or metadata services (except album cover lookups as below), or MeTime's own servers; those follow the third-party
  service rules above, and a MeTime server needs its own amendment (Simplicity).
- **Album covers for local music:** for a music album the user added from their own folders, the
  app MAY look up a cover online when the album has none or only a low-resolution one (owner's
  decision, 2026-12-21). Such requests MUST:
  - send only the album's artist and album names as read from the files' tags (never file or
    folder names, paths, track lists, listening history or anything else from the library; song
    titles only as "Artist's photo" below allows), plus
    the app identification the service's published rules require (the app's name, version and a
    public MeTime contact address, never anything about the user or the install);
  - go only to public music catalogue or cover-art services whose published terms allow use in a
    paid app without a separate signed or negotiated agreement, or that have confirmed in writing
    (an email is enough) that a paid app may use them this way; the service, its terms and the
    sentence or confirmation that allows this are recorded in the feature's research, and the app
    follows the service's rate limits and identification rules. A service whose terms are unclear
    and that hasn't confirmed yet MAY be used in development builds only: its confirmation is a
    release blocker, and without it the lookup MUST be off or removed in the release;
  - happen once per album (when it's added, when its cover changes, or when the user asks again),
    with the result, including "not found", kept on the device so viewing the Library never sends
    anything;
  - carry no identifiers (no cookies, no referrer, no account or install ID) and never be used for
    analytics, profiling or advertising;
  - be covered by a setting that turns them off (it MAY be on by default), be listed in the privacy
    policy and store privacy declarations, and be covered by the no-network tests.
  - **Artist's photo:** when no cover is found, the app MAY look up the artist's photo by the
    artist's name under these same rules, and show it with its author and licence. Only when that
    name matches no artist, or more than one, MAY it also send the album's title and at most three of
    its song titles, to tell who the artist is. When that doesn't settle it, no photo is shown.
  The cover found is stored with the album like any other picture; the user's own files are never
  changed.
- Files in a user's local folders, and their names and paths, MUST NOT be uploaded. Sync carries
  only references and user state (playlists, progress, notes) for local items, never the files.
- **Moving to a new phone:** the library (items, notes, playlists, history and settings) MUST be
  included in each platform's built-in backup and phone-transfer features (iCloud backup, encrypted
  computer backups and Quick Start on iOS; Google backup and device-to-device transfer on Android),
  so a new phone restored from the old one has the same library. These OS features are controlled
  by the user and are the only exception to "never leaves the device" for library data, including
  local-file references. Caches, working copies, quarantined and migration-backup copies, and the
  diagnostics install ID MUST be excluded. Both platforms follow the same policy (Principle IV).

Rationale: A personal library of what someone wants to watch, hear and read is sensitive, and
users only trust a local-first app if it actually stays theirs.

### IV. Cross-Platform Parity

- iOS and Android MUST ship the same user-facing features. A feature is only "done" when it works
  on both platforms, unless the spec documents a platform limitation.
- Integration with the operating system (share sheet, background tasks, notifications) MUST use
  each platform's native mechanism and follow its conventions.
- Domain logic (content model, URL/source parsing, playlists, sync and conflict rules) MUST be
  written once, or specified once and verified by shared tests, so the two platforms cannot
  drift apart.

Rationale: Users move between devices and platforms. Sync only makes sense if the same library
behaves the same way everywhere.

### V. Test-First for Core Logic

- Tests MUST be written before the implementation, and seen to fail, for domain and data logic:
  share-payload parsing and source detection, local persistence and schema migrations, playlist
  operations, sync/conflict resolution, and insights aggregation and topic classification.
- Every local schema migration MUST have a test proving that existing user data survives it
  without loss.
- The sync client and server MUST have contract tests, following Principle VII.
- Share-extension and intent entry points MUST have at least one automated end-to-end or
  integration test per platform.

Rationale: The bugs that hurt this product most, such as lost saves, corrupted libraries and sync
conflicts, show up only in logic layers and only on real data. Testing these first is cheaper
than recovering a user's library.

### VI. Private, Honest Insights

- Insights (e.g. time by topic, by media type, by source app, with local folders counted as a
  source) MUST be computed on the device from
  the user's own library and engagement data. They MUST work offline and without an account.
- Topic classification MUST run on the device by default. Any cloud-based classification MUST be
  opt-in, MUST send only the minimum item metadata needed (never engagement history), and MUST
  be explained to the user before it is turned on.
- Every insight MUST be traceable to the items and events behind it, and MUST say when a figure
  is estimated (e.g. a duration taken from item length rather than measured time) rather than
  presenting it as exact.
- Insights MUST reflect the user's choices without manipulation: no streaks, guilt prompts or
  engagement-maximizing nudges unless a spec explicitly justifies them and the user can turn them
  off. Users MUST be able to edit or delete engagement history, and insights update to match.

Rationale: Insights are about the user, for the user. They are only useful if they are accurate
enough to trust, and only acceptable if the most personal data MeTime holds stays private.

### VII. Contract-First Sync API & App Compatibility

The sync service's contract is designed and agreed before it is implemented, and app versions
already installed on users' devices MUST keep working.

- A new or changed sync endpoint starts with a written contract: URL, method, authentication and
  permissions, request parameters and body, response body for each status code, and error format.
  The contract goes in the feature's spec or plan.
- Contract tests for the endpoint are written next, sent the way each app sends the request, and
  MUST fail before the implementation exists.
- The backend MUST publish an OpenAPI schema generated from the code. The schema is committed, and
  every pull request that changes it shows the diff, so contract changes are visible in review.
- For an existing API version, the URL, method, status codes, content type and response shape MUST
  stay the same. Adding fields is allowed; removing or renaming fields, or changing a value's type,
  is not. Breaking changes go into a new API version and MUST NOT change an existing one in place.
- An old API version is retired only when request data (the app version each client reports) shows
  no supported app version still depends on it.

Rationale: The apps can't be updated in lockstep with the server, and old versions stay installed.
Agreeing on the contract first keeps the server and both apps consistent.

### VIII. Separation of Concerns

Each layer has one job, and code lives in the layer that owns that job.

- **UI** renders state and forwards user actions. It contains no business rules, persistence or
  network calls.
- **Domain logic** (content model, source parsing, playlists, insights, sync and conflict rules)
  is plain code that doesn't depend on UI frameworks or platform APIs, so it can be unit-tested and
  shared across platforms (Principle IV).
- **Data access** (local database, file storage for downloads, user-added local folders, sync
  client) sits behind
  repository interfaces. The rest of the app never talks to the database or network directly.
- **External services and platform integrations** (content sources and their metadata APIs,
  sync backend, share extension/intent, background tasks, notifications) are reached only through
  one adapter each, with explicit timeouts, so they can be replaced with fakes in tests.
- **Shared state** MUST be immutable or have a single owner. Functions return new values instead
  of modifying shared structures.
- On the backend, request handlers deal with HTTP only (authentication, validation, response);
  business rules live in domain/service code, and data access lives in the data layer.

Rationale: Mixed responsibilities make bugs hard to find and code hard to test, and they make it
impossible to share logic between iOS and Android.

### IX. Traceability & Testability

Every change can be traced from its reason to its tests and its behavior in production.

- **Traceability chain:** each change links spec → plan → tasks → pull request → commits. Pull
  requests reference their spec or issue, and commit messages explain why, not only what.
- **Unit tests:** domain logic MUST have unit tests that run without a network, a device or real
  user data. Contract and integration tests cover behavior across process and network
  boundaries; unit tests cover the logic behind them.
- **Determinism:** tests MUST be deterministic and leave no data behind. They create their own data
  (fixtures, fakes for every adapter) instead of relying on live sources or existing records.
- **Logging:** the backend MUST log a request ID, endpoint, status, duration, platform and app
  version in a structured format, and keep logs at least 30 days. The apps log with levels and
  categories, and app logs never leave the device except as part of an opt-in diagnostics report
  (Principle III).

Rationale: Knowledge about how the system behaves has to stay current and checkable, not be
rebuilt from memory or logs after something breaks.

### X. Security by Design

Security is part of every design decision, not a later review step.

- **Least privilege by default:** backend endpoints require authentication unless they are
  deliberately public, and each public endpoint is documented as such. Users can read and change
  only their own data, and object-level permission checks are covered by tests.
- **Untrusted input:** everything shared into the app (URLs, text, files), read from local
  folders (media files and their embedded metadata), fetched from content sources (metadata,
  HTML, feeds, downloads) or received by the backend is untrusted. It MUST be
  validated before use, and rendered content MUST NOT be able to run script in the app's
  context. Database queries MUST use parameters.
- **Least-privilege file access:** the app reads only folders the user explicitly picks, through
  the platform's scoped mechanism (iOS security-scoped bookmarks / document picker, Android
  Storage Access Framework persistable URI permissions). It MUST NOT request broad storage or
  photo-library permissions to support local folders.
- **No test or debug code in production:** test-only endpoints, debug menus and debug flags MUST
  NOT be reachable in release builds or the production backend.
- **Secrets in transit:** tokens and secrets travel in headers, never in URLs or query strings,
  because URLs end up in logs. HTTPS everywhere with HSTS on the backend, and rate limits on
  login, registration, password reset and write endpoints.
- **Personal data in logs:** logs MUST NOT contain passwords, auth tokens, push tokens, full email
  addresses or the contents of a user's library.
- **Dependencies:** they stay on supported versions. Security releases for the platform SDKs,
  frameworks and their dependencies are applied within 14 days.

Rationale: Real user accounts and a personal record of what someone watches, hears and reads are at
stake. Security added afterwards leaves gaps such as hard-coded keys and public test endpoints.

### XI. Explicit Error Handling

Errors are expected, handled specifically, and reported honestly.

- **No silent failures:** catch-all handlers that swallow errors (an empty `catch`, `try?`
  discarding a meaningful failure, `except Exception: pass`) are forbidden. Catch the specific
  errors the code can handle and let others propagate to a top-level handler.
- **Logging:** every caught error is either handled with a clear outcome or logged with context
  (operation, identifiers), never swallowed with a generic message.
- **Honest UI:** the user is told when something fails (a save, sync, download or metadata fetch)
  and what they can do about it. A failure is never shown as success.
- **Failing dependencies:** when a content source, the network or the sync backend fails, the app
  degrades gracefully: it times out, keeps the local data, and retries later. It never hangs or
  loses data (Principles I and II).
- **Missing local files:** when a local file is moved, deleted or its folder access is revoked,
  the item stays in the library marked unavailable, with a way to locate or re-grant access. It is
  never silently removed, and its history and playlist entries are kept.
- **Backend errors:** invalid input returns 400 with field errors, a missing resource 404, missing
  authentication 401/403. 5xx is reserved for genuine server faults, errors MUST NOT be returned
  with 200, and all API errors use one consistent JSON format with no stack traces.
- **Monitoring:** unexpected backend exceptions MUST be reported to an error-monitoring service.
  App crash and error reporting MUST NOT include personal data, and if it uses a third-party SDK
  it follows the third-party service rules in Principle III.

Rationale: Hidden errors make problems invisible until users report them, and in a save-for-later
app an unreported failure usually means a lost item.

## Platform & Data Constraints

- **Platforms**: iOS and Android phones and tablets are first-class targets. Desktop and web clients
  are out of scope unless a spec explicitly adds them.
- **Content model**: MeTime saves *references* (URL, title, source, thumbnail, duration,
  user-added notes and state) plus the user's engagement events (saved, opened, finished, time
  spent) and derived topics. The user may choose to download content (e.g. audio, video, HTML) if the content is downloadable. If the content is downloaded then playback happens within the app. Otherwise playback can happen within the app (through embed links) if the content source supports it. Otherwise playback will happen through the app that sourced the content which is the least desirable mode because it allows the user to be distracted by other content. The user decides whether items open in their source app first: a setting ("Open items in their apps") opens an item in its source's app when that app is installed, and otherwise in MeTime in the order above. That setting MAY be on by default (owner's decision, 2026-12-04), and the user MUST be able to turn it off in Settings.
- **Source support**: Recognized sources (e.g. YouTube, TikTok, Facebook, Spotify, major podcast apps, RSS Feeds,
  article URLs and local folders) get richer metadata. Supporting a new source MUST NOT require changing the
  storage schema; source-specific data belongs in extensible metadata.
- **Local folders**: users can add device folders containing audio or video. MeTime references
  the files in place and MUST NOT copy, move, rename or delete them. It indexes supported media
  types, reads embedded metadata (title, artist, duration, artwork) and picks up files added to or
  removed from the folder. Removing a folder from MeTime removes its items from the library only
  after the user confirms, and never touches the files.
- **Data durability**: Local schema changes MUST be versioned, forward-migrated and non-lossy.
  User data MUST never be silently discarded during a migration, an upgrade or a reinstall that
  has a sync backup.
- **Performance**: Browsing the library and playlists, and loading insights, MUST stay responsive
  (no visible jank) with at least 10,000 saved items and their engagement history on a mid-range
  device. Insights MAY be precomputed incrementally to meet this. Scanning local folders MUST run in
  the background and incrementally, so a large folder never blocks the UI.
- **Accessibility**: UI MUST support platform screen readers, dynamic type and sufficient color
  contrast (WCAG 2.1 AA as the reference).
- **Language**: The app must display its own text strings in the device's language.
- **User Experience**: MeTime MUST feel native and look distinctive.
  - **Native foundation:** the UI MUST follow the system theme (light/dark). Navigation,
    controls, gestures and system integrations MUST use each platform's own conventions and
    current design language (Material 3 Expressive on Android, Apple's current design language,
    including Liquid Glass, on iOS/iPadOS).
  - **Bold, content-driven identity:** within that foundation, the app MUST have a striking
    visual identity rather than a plain, default look. Color comes from the user's own content
    (thumbnails and artwork). Typography is large and confident, imagery is generous, motion
    carries meaning, and insights are presented visually rather than as tables.
  - **Complete, rich items:** saved items MUST look complete, with a title and picture, wherever
    any means this constitution allows can provide them. When a source restricts its details, the
    app MUST try what the sharing app provided, the operating system's services and the source's
    own public embed or details addresses before falling back to a placeholder. A poorer
    experience is acceptable only where no allowed means exists, and the spec MUST say so.
  - **Accessibility still wins:** the visual identity MUST NOT break WCAG 2.1 AA contrast, system
    text sizes, screen readers or the system's reduce-motion and reduce-transparency settings.
  - **References:** the reference apps and visual ideas in the app-core spec
    (`specs/001-app-core-settings/spec.md`, Design Direction) are the benchmark for new screens.
  - Any design that departs from platform conventions MUST be raised during development for a
    decision on whether to change it or keep it.
- **Secrets**: credentials MUST come from the environment or the platform secure store. They MUST
  NOT appear in code, configuration fallbacks, URLs, logs, documentation or commit messages.
- **Server data safety**: production data belongs to users. A database snapshot MUST be taken
  before applying migrations to production, before a major database upgrade and before switching
  traffic. Nothing writes to production (data, configuration or servers) without the owner's
  explicit approval for that action; access granted for reading does not extend to writing.
  Production data dumps MUST stay outside the repository and shared locations, and local copies
  MUST NOT send real email or push notifications except to team members or test accounts.

## Development Workflow & Quality Gates

- Every feature goes through the Spec Kit flow: `/speckit-specify` → (`/speckit-clarify`) →
  `/speckit-plan` → `/speckit-tasks` → `/speckit-implement`. The plan's Constitution Check MUST
  pass, or the plan MUST justify each violation in its Complexity Tracking table.
- **Simplicity**: Build the smallest thing that satisfies the spec. New dependencies, services
  or abstraction layers MUST be justified in the plan. Server-side components exist only to
  support sync and accounts.
- **Merge gates**: All tests pass on both platforms in CI, lint and static analysis are clean,
  and a reviewer has checked the change against Principles I–XI. Any change that touches the
  share flow, persistence or sync MUST be reviewed specifically for data-loss risk.
- **Releases**: The app uses semantic versioning. Any release containing a schema migration MUST
  be tested by upgrading from the previous public release with a populated library.
- **Engineering bar**: when implementing features and writing code, act as a staff software
  engineer: review your own technical design, readability, performance, security and
  testability, and check that the code does what you intended.
- **Branches**: all work happens on a branch and reaches `main` through a pull request; nothing
  is committed directly to `main`. Long-running branches are avoided in favor of small pull
  requests.
- **Out-of-scope findings**: bugs, security issues and stale configuration found during other
  work are recorded in `CLEANUP.md` (without secret values) instead of being fixed out of scope,
  and fixed when that area is next touched.
- **Conventions**: project conventions and day-to-day commands are kept in `CLAUDE.md`.
- **Documentation separation**: `spec.md` is technology-agnostic (user value, business outcomes).
  `plan.md` specifies architecture, data contracts, migrations and a **Constitution Check**
  listing each principle it touches and how it complies.
- **Docs**: architecture notes, runbooks and design decisions are recorded in the tracked `docs/`
  directory, appended to the relevant existing file where one exists.
- **Code review**: always review code using the code-reviewer agent before pushing to GitHub. Fix
  all medium or higher issues and iterate with the code-reviewer until none are left.
- **PR checklist**: PR review MUST verify parameterized queries, the authentication/public
  classification of new endpoints, secret handling, untrusted-input handling, migration safety
  (Data durability) and tests per Principles V and IX.

## Governance

- This constitution supersedes other project practices and conventions. Where a spec, plan or
  task conflicts with it, the constitution wins until it is amended. Specs, plans and task lists
  MUST include a constitution check, and reviewers MUST reject changes that violate a principle
  without a recorded, approved exception.
- **Amendments**: An amendment is proposed by pull request to this file (drafted via
  `/speckit-constitution`). It states the reason and the version change and, if existing
  features are affected, includes a migration or compliance plan. The project owner approves
  amendments.
- **Versioning**: MAJOR for removing or redefining a principle in a way that breaks earlier
  rules; MINOR for adding a principle or section or materially expanding guidance; PATCH for
  clarifications and wording.
- **Compliance**: Every plan runs a Constitution Check, and every code review checks the change
  against the principles. Complexity or deviations MUST be documented and justified in the
  relevant plan. Compliance is reviewed again whenever this constitution is amended.

**Version**: 2.7.0 | **Ratified**: 2026-11-28 | **Last Amended**: 2026-12-23
