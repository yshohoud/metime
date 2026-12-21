# Feature Specification: App Core & Settings Screen

**Feature Branch**: `001-app-core-settings`

**Created**: 2026-11-28

**Status**: Draft

**Input**: User description: "App core and settings screen"

## Overview

This feature is the foundation every later MeTime feature builds on: the installable iOS and
Android app, its main navigation, the on-device library that stores everything the user saves,
first launch, and the Settings screen. It does not deliver saving, playback, playlists, insights,
local folders, downloads or accounts. Those arrive in their own features and plug into the
navigation, library and Settings defined here.

## Clarifications

### Session 2026-11-28

- Q: Should the Playlists and Insights tabs appear in the app before those features are built? → A: Yes. All four tabs are shown from the start, and Playlists and Insights show a designed empty state until their features ship.
- Q: When a user turns on "usage diagnostics", what should MeTime be allowed to send? → A: Technical health only: handled errors and performance timings (launch, screen load). No feature or screen usage.
- Q: Should MeTime offer an optional app lock (Face ID, Touch ID, fingerprint or device passcode)? → A: Out of scope for this feature; consider it as a later feature.
- Q: Should the library move to a new phone? → A: Yes, through each platform's built-in phone-upgrade features (iCloud backup and Quick Start on iOS; Google backup and device-to-device transfer on Android). Caches, damaged and backup copies, and the diagnostics install ID are excluded.
- Q: If the library on the device can't be read, what should MeTime do? → A: Try to repair it automatically, recovering what it can into a new library, and only if that fails start a new empty library. The damaged copy is always kept.

## User Scenarios & Testing *(mandatory)*


### Session 2026-11-29

- Q: Should crash reports and usage diagnostics be on by default, and where do their controls go?
  → A: On by default (opt-out), with the controls at the bottom of Settings. Constitution III was
  amended to 2.0.0 to allow this for crash reports and technical diagnostics only; product
  analytics and experiments stay opt-in.

### User Story 1 - Open the app and find my way around (Priority: P1)

A new user installs MeTime on their phone or tablet and opens it. With no account, no sign-up and
no network, they land in the app straight away and can move between its main areas. Each area
that has nothing in it yet explains, in one or two sentences, what it will hold and how to get
started (for example, the Library explains how to save something by sharing it from another
app).

**Why this priority**: Every other feature needs an app that launches reliably and a place to
live. Without this, nothing else can ship or be tested on a real device.

**Independent Test**: Install the app on a clean iOS device and a clean Android device in airplane
mode, open it, and visit every main area. It delivers value as the shell that all later features
are demonstrated in.

**Acceptance Scenarios**:

1. **Given** a freshly installed app and no network connection, **When** the user opens it,
   **Then** the Library is shown without any sign-in, sign-up, permission request or blocking
   screen.
2. **Given** the app is open, **When** the user selects each main area (Library, Playlists,
   Insights, Settings), **Then** that area opens and the user can return to any other area in
   one tap.
3. **Given** an area with no content yet, **When** the user opens it, **Then** it shows a short
   explanation of what the area is for and what the user can do next.
4. **Given** the user leaves the app and returns later, **When** it reopens, **Then** it restores
   the area the user was last in, unless they left the app 24 hours or more ago, in which case it
   opens on the Library.

---

### User Story 2 - The app feels native and looks striking, in light or dark (Priority: P1)

The user opens MeTime and it immediately feels at home on their device: navigation, controls and
gestures work the way they expect on Android or on iPhone and iPad. But it doesn't look like a
plain system app. It has a bold, warm visual identity that makes "me time" feel like a treat, with
color drawn from the content, large confident headings and motion that responds to what the user
does. The same user may have dark mode, large text, reduced motion and a screen reader turned
on, and the app respects all of them without losing its character.

**Why this priority**: The constitution requires native conventions, a distinctive visual
identity and WCAG 2.1 AA. Setting the visual foundation in the shell means every later screen
inherits it instead of having to be restyled afterwards.

**Design references**: see [Design Direction](#design-direction).

**Independent Test**: Switch the device between light and dark mode, the largest text size and
the screen reader on each platform, and walk through every main area and the Settings screen.

**Acceptance Scenarios**:

1. **Given** the app is open, **When** the user switches the system between light and dark mode,
   **Then** the app follows the change immediately without a restart.
2. **Given** the largest system text size, **When** the user visits any screen in this feature,
   **Then** all text is readable, nothing is cut off, and the layout stays usable.
3. **Given** the system screen reader is on, **When** the user navigates every screen in this
   feature, **Then** every control has a meaningful label and can be activated.
4. **Given** a tablet, **When** the app is used in portrait or landscape, **Then** the layout uses
   the larger screen in the platform's usual way rather than showing a stretched phone layout.
5. **Given** the system's reduce-motion or reduce-transparency setting is on, **When** the user
   moves around the app, **Then** decorative motion and translucency are replaced by simple,
   still alternatives, and nothing becomes harder to read or use.
6. **Given** the app is shown side by side with the reference apps for its platform (see Design
   Direction), **When** reviewers compare them, **Then** MeTime's main areas and Settings are
   judged to have a comparable level of visual polish and to feel native to that platform.

---

### User Story 3 - Adjust how MeTime works in Settings (Priority: P2)

The user opens Settings to see and change how MeTime behaves: their privacy choices, how much
storage MeTime uses, their data, and information about the app. Every choice
takes effect immediately, is remembered after the app closes, and works offline.

**Why this priority**: Settings is where every later feature adds its options, and privacy
choices must exist before any feature can send data off the device. The app can still be
demonstrated without it.

**Independent Test**: Change each setting, force-quit the app, reopen it offline and confirm each
setting kept its value.

**Acceptance Scenarios**:

1. **Given** a new install, **When** the user opens Settings, **Then** crash reports and usage
   diagnostics are on, the Privacy section at the end of Settings explains what each sends, to
   whom and why, and either can be turned off; turning one off stops sending at once.
2. **Given** a data-sharing setting the user turned off, **When** they turn it back on, **Then**
   the app first explains in plain language what is shared, with whom and why, and the setting
   is only turned on after the user confirms.
3. **Given** the user changes any setting, **When** they force-quit and reopen the app, **Then**
   the setting keeps its new value.
4. **Given** the user opens the Storage section, **When** it loads, **Then** it shows how much
   device storage MeTime is using.
5. **Given** the user opens About, **When** it loads, **Then** it shows the app version, the
   privacy policy, open-source licenses and a way to contact support.
6. **Given** a setting belongs to a feature that hasn't been released yet, **When** the user opens
   Settings, **Then** that setting is not shown (no disabled or "coming soon" entries).

---

### User Story 4 - Own my data: export and erase (Priority: P3)

The user wants a copy of everything MeTime holds about them, or wants to start fresh. From
Settings they can export their whole library to a file in an open, documented format and share or
save it wherever they like, or erase all MeTime data from the device after a clear confirmation.

**Why this priority**: The constitution (Principle III) requires export and deletion. It matters
most once there is content to export, so it can follow the other stories.

**Independent Test**: With sample data in the library, export it, open the file outside MeTime to
check it is complete and readable, then erase all data and confirm the app returns to its
first-launch state.

**Acceptance Scenarios**:

1. **Given** a library with content, **When** the user chooses Export, **Then** MeTime produces a
   single file containing all saved items with their notes, playlists, engagement history and
   settings, and offers
   the system share/save sheet.
2. **Given** an empty library, **When** the user chooses Export, **Then** a valid file is still
   produced, containing no items.
3. **Given** the user chooses Erase all data, **When** they confirm, **Then** the confirmation
   states exactly what will be deleted (library, history, settings and downloads) and that
   files in the user's own local folders will not be touched, and the confirmation requires a
   deliberate second action.
4. **Given** the user confirms erasing, **When** it completes, **Then** the app returns to its
   first-launch state, and no MeTime data remains on the device except the app itself.

---

### Edge Cases

- The device is low on storage when the app starts for the first time or after an upgrade: the app
  still opens and tells the user that saving may fail, rather than crashing.
- The library on the device can't be read (for example, corrupted after an OS crash): the app keeps
  the damaged copy and never deletes it. It automatically tries to recover what it can into a new
  library. If recovery works, the app opens with the recovered library and tells the user how many
  items, playlists and notes were recovered and that some data may be missing. If recovery fails,
  the app opens with a new, empty library and tells the user. In both cases the user can export
  whatever can be read from the damaged copy, and can keep using the app straight away.
- The app is upgraded to a version with a newer library format: existing data is migrated with no
  loss before the library is shown. If the migration fails, the previous data is kept intact and
  the user is told.
- The app is opened from a share action or a link before the user has ever opened it directly:
  first-launch setup still happens without extra steps.
- Export is interrupted (the app is closed or the device locks): no partial file is presented as
  complete, and the user can retry.
- Erase is interrupted: on next launch the app finishes erasing, rather than leaving a
  half-deleted library.
- The system language is right-to-left: layouts mirror correctly.
- The user changes the system language or text size while the app is open: the app updates
  without a restart.

## Requirements *(mandatory)*

### Functional Requirements

**App shell & navigation**

- **FR-001**: The app MUST be available on iOS and Android phones and tablets, with the same
  features on both platforms (Constitution IV).
- **FR-002**: The app MUST open and be fully usable without an account, sign-in or network
  connection (Constitution I).
- **FR-003**: The app MUST provide four main areas: Library, Playlists, Insights and Settings,
  reachable from anywhere in the app with one tap, using each platform's standard top-level
  navigation pattern.
- **FR-004**: The Library MUST be the default area on first launch.
- **FR-005**: Each main area MUST show an empty state that explains its purpose and the user's
  next step when it has no content. Playlists and Insights MUST be present from the first release
  and show their empty state until their features ship. Until then, their empty states describe
  what will appear there and point the user to saving content (the one step that will fill them). This is a deliberate exception to the
  "nothing unreleased is shown" rule in FR-017, which applies only to Settings entries.
- **FR-006**: When the app is reopened less than 24 hours after the user last left it (sent it to
  the background or closed it), it MUST restore the area the user was in. Otherwise it MUST open
  the Library.
- **FR-007**: The app MUST NOT show onboarding screens, permission requests or account prompts on
  first launch. Permissions are requested only when the user starts an action that needs them.

**On-device library foundation**

- **FR-008**: The app MUST keep a durable, on-device library that is the source of truth for all
  user content (saved items, playlists, engagement history) and settings (Constitution I).
- **FR-009**: Changes to the library's format between app versions MUST be versioned and
  migrated forward without data loss. A failed migration MUST leave the previous data intact.
- **FR-010**: If the library can't be read, the app MUST NOT delete or overwrite it. It MUST keep
  the damaged copy, automatically recover what it can into a new library, and open with that
  library. If nothing can be recovered, it MUST open with a new, empty library. It MUST tell the
  user what happened (including how many items, playlists and notes were recovered), and MUST
  offer to export whatever can still be read from the damaged copy. While recovery runs the app
  shows its progress. Recovery MUST finish (succeed or fall back to an empty library) within 30
  seconds for a 10,000-item library on a mid-range device, after which the app is fully usable.
- **FR-011**: The library MUST be able to hold all item kinds the README describes (videos,
  podcast episodes, articles, generic links and local media files) and source-specific details
  without a format change when a new source is added.

**Look, feel & accessibility**

- **FR-012**: The app MUST follow the system light/dark theme and update immediately when it
  changes. There is no in-app theme override.
- **FR-013**: Each platform's UI MUST follow that platform's own design conventions (navigation,
  controls, typography, motion). Any deviation MUST be raised as a decision before it ships.
- **FR-014**: All screens in this feature MUST support the system screen reader, system text
  sizes up to the largest, right-to-left languages and WCAG 2.1 AA color contrast.
- **FR-015**: On tablets, layouts MUST adapt to the larger screen and to both orientations.
- **FR-015a**: The app MUST have a distinctive visual identity built on each platform's current
  design language, following the Design Direction section: color drawn from content, expressive
  typography, generous imagery and meaningful motion (Constitution, User Experience).
- **FR-015b**: Color taken from content (thumbnails, artwork) MUST always be adjusted so that text
  and controls on top of it meet WCAG 2.1 AA contrast in both light and dark themes. When an item
  has no artwork, a consistent MeTime brand color is used instead. The brand color is
  **RGB 81, 94, 231 (#515EE7)**, a vivid indigo blue. Like content colors, it is adjusted where
  needed to meet contrast. White text on it, and the brand color as text on white, both reach
  5.12:1, so it works as-is in the light theme. On near-black dark-theme backgrounds it reaches
  only 4.10:1, so the dark theme uses a lighter shade of it for text and small icons.
- **FR-015c**: The app MUST respect the system's reduce-motion and reduce-transparency settings,
  replacing decorative motion and translucency with still, opaque alternatives.
- **FR-015d**: Empty states for Library, Playlists and Insights MUST be designed as part of the
  visual identity (illustration or imagery, a short headline and the next step), not plain text
  lines.

**Settings**

- **FR-016**: Settings MUST be organized into these sections:
  - **Privacy** (the last section): usage diagnostics and crash reports. Both are **on by
    default**; the section explains what each sends, to whom and why, and either can be turned
    off, which takes effect immediately and deletes anything queued (Constitution III v2.0).
    Turning one back on shows the explanation and asks for confirmation. **Crash reports** send crash details. **Usage diagnostics** send
    technical health data only: handled errors and performance timings (app launch and screen
    load times). Neither sends which features or screens the user uses, or anything about their
    content.
  - **Storage**: total device storage used by MeTime.
  - **Your data**: export library, erase all data.
  - **About**: app version and build, privacy policy, open-source licenses, contact support.
- **FR-017**: Settings for features that have not shipped yet MUST NOT appear. Each later feature
  adds its own settings when it ships: for example, playback preference (playback), cloud topic
  classification (insights), downloads and a storage breakdown (downloads), folders (local
  folders), and account, sync and account deletion (accounts).
- **FR-018**: Every setting MUST take effect immediately, persist across restarts and upgrades,
  and work offline.
- **FR-019**: Settings MUST be stored on the device. They are part of the library export and,
  once accounts exist, part of what sync carries.

**Your data**

- **FR-020**: Users MUST be able to export their entire library (items with their notes,
  playlists, engagement history, settings) to a single file in an open, documented, human-readable format, and save or
  share it through the system share sheet. Downloaded media and local-folder files are not
  included in the export. Local-folder items are exported with their title, details and notes,
  but without the file's name, location or any platform reference to it, because the export file
  may be uploaded wherever the user chooses (Constitution III).
- **FR-021**: Export MUST NOT present a partial file as complete if it is interrupted.
- **FR-022**: Users MUST be able to erase all MeTime data on the device after a confirmation that
  lists what will be deleted, states that files in the user's own folders are not touched, and
  requires a deliberate second action.
- **FR-023**: Erasing MUST remove the library, engagement history, settings, downloads and cached
  data, and return the app to its first-launch state. An interrupted erase MUST complete on the
  next launch.

**Privacy, errors & diagnostics**

- **FR-024**: The app MUST NOT send any data off the device in this feature except crash reports
  and usage diagnostics while their settings are on (on by default). With both turned off,
  nothing is sent (Constitution III).
- **FR-025**: Crash and diagnostic reports, when enabled, MUST NOT include library contents, file
  names, paths, URLs the user saved or account identifiers (Constitution X, XI).
- **FR-026**: Any failure in this feature (storage full, unreadable library, failed export,
  failed erase) MUST be shown to the user in plain language with a next step. Failures MUST NOT be
  silent or shown as success (Constitution XI).

**Moving to a new phone**

- **FR-027**: The library (items, notes, playlists, engagement history and settings) MUST be
  included in the platform's built-in backup and phone-transfer features, so that setting up a new
  phone from the old one's backup or transfer restores the same library. On iOS: iCloud backup,
  encrypted computer backups and Quick Start. On Android: Google backup and device-to-device
  transfer (Constitution III, "Moving to a new phone").
- **FR-028**: Caches, working copies, quarantined and migration-backup copies, and the diagnostics
  install ID MUST be excluded from those backups and transfers. Opt-in privacy settings are
  restored as they were. Items that point to files in local folders arrive marked unavailable
  until the user grants access again on the new phone (local folders feature).

### Key Entities

- **Library**: The on-device store of everything the user has in MeTime. It has a format version
  and holds the entities below.
- **Content Item**: Anything saved or added: a video, podcast episode, article, generic link or
  local media file. Has a kind, source, title, optional thumbnail and duration, user notes and
  state, and extensible source-specific details. (Defined here so the library can hold it;
  created by later features.)
- **Playlist**: A user-named, ordered collection of content items. (Created by a later feature.)
- **Engagement Event**: A record that the user saved, opened, finished or spent time on an item.
  (Recorded by later features.)
- **Settings**: The user's choices (privacy options, last-used area, and options added by later
  features). Part of the library.
- **Library Export**: A single file in an open format containing the library's items, playlists,
  engagement history and settings, with a format version and creation date.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: On a mid-range device, the app shows a usable Library within 2 seconds of a cold
  start and within 1 second of returning from the background. Launches that repair or upgrade the
  library are excluded; those are bounded by FR-010 (30 seconds) and show progress. The splash
  screen then stays 1 second longer by the owner's choice (2026-12-18), so a cold start may take
  3 seconds in all; the 2 seconds above are measured without it. On iOS this, and the app's
  picture on the launch screen, go against Apple's guidance that a launch screen carry no branding
  and pass quickly (Human Interface Guidelines, Launching:
  https://developer.apple.com/design/human-interface-guidelines/launching); the owner chose both.
- **SC-002**: 100% of the app's functions in this feature work in airplane mode with no account.
  Links that open external web pages (privacy policy, support) are excluded; offline, they show
  the platform's standard "no connection" behavior.
- **SC-003**: In usability testing, 90% of first-time users can find each main area and Settings
  within 10 seconds, without help.
- **SC-004**: Every screen in this feature passes an accessibility audit on both platforms:
  every control has a screen reader label, text is readable at the largest system size, and all
  text meets WCAG 2.1 AA contrast in light and dark themes.
- **SC-005**: Zero data loss across app upgrades: a library with 10,000 items, migrated forward
  across every released format version, keeps every item, playlist, event and setting.
- **SC-006**: An export of a 10,000-item library completes in under 30 seconds and contains
  every item, playlist, event and setting.
- **SC-007**: After Erase all data, a check of the app's storage finds no MeTime user data
  remaining.
- **SC-008**: With both privacy settings turned off, network monitoring during a full walk
  through this feature shows no data sent off the device; with the defaults, only crash reports
  and usage diagnostics go to the diagnostics provider.
- **SC-009**: In a design review against the reference apps for each platform, every screen in
  this feature is judged both native to its platform and visually distinctive (not a default
  system look), by the project owner and at least two test users.
- **SC-010**: In usability testing, at least 80% of test users describe the app's look with
  positive, distinctive words (for example "beautiful", "warm", "fun") rather than neutral ones
  ("plain", "standard").
- **SC-011**: After backing up the old phone (or transferring directly) and setting up a new phone
  from it, the 10,000-item sample library opens on the new phone with every item, playlist, note
  and setting, on both platforms, and none of the excluded files are present.

## Design Direction

MeTime should feel native on each platform and look bold. The reference apps below show how to
get personality from color, motion, artwork and typography while keeping each platform's own
controls and navigation. They are references for look and feel only; their features don't matter.

### Reference apps

**iOS / iPadOS**

1. **Flighty** (Apple Design Award winner): bold data visualisation, rich detail cards, Live
   Activities and widgets. The model for making Insights feel exciting rather than like a
   spreadsheet.
2. **Gentler Streak** (Apple Design Award winner): warm illustration, expressive color and
   friendly charts on standard iOS layouts. It shows time-use insights without guilt or streak
   pressure, matching Constitution VI.
3. **Apple Music, the Now Playing screen and the album view**: backgrounds that take their color
   from the artwork, animated cover art, large headings and Apple's current Liquid Glass design
   language. The look for item details and the player.

**Android**

1. **Pixel Weather**: a showcase for Material 3 Expressive, with bold shapes, playful motion,
   large expressive type and lively backgrounds that are still recognisably Google.
2. **Pocket Casts**: each podcast's artwork sets the screen's colors, plus a polished player and
   an annual listening recap. Very close to MeTime's own content.
3. **Spotify, the Wrapped recap only**: full-screen, swipeable story cards with big numbers and
   bold color. The format for an Insights summary such as "Your month of me time". The rest of
   Spotify does not feel native and is not a reference.

### Ideas for MeTime

- **Color from content**: screens take their color from the thumbnails and artwork of the user's
  saved content, so the library looks like the user's own collection rather than a list of links
  (within the contrast rule in FR-015b).
- **Confident typography and imagery**: large headings and generous use of thumbnails.
- **Motion with meaning**: a satisfying moment when something is saved, and smooth transitions
  from the library to an item and back.
- **Insights as visual stories**: insights are shown as visual stories and cards, not tables.

In this feature, these ideas shape the app shell, the empty states, the navigation and Settings.
Later features (saving, item details, playback, insights) apply them to their own screens.

## Assumptions

- **Main areas**: Library, Playlists, Insights and Settings are the top-level areas, based on
  the README. Playlists and Insights show only their empty state until their features ship.
- **No onboarding**: first launch goes straight to the Library. The Library's empty state
  explains how to save content. A guided tour can be added later by its own feature.
- **No theme override**: the constitution requires following the system theme, so Settings has
  no light/dark choice.
- **Settings scope**: only settings that work in this feature (Privacy, Storage, Your data,
  About) are shown. Later features add their own settings (FR-017).
- **No app lock**: an optional app lock (Face ID, Touch ID, fingerprint or device passcode) is out
  of scope for this feature. The device's own lock protects the library until a later feature
  adds one.
- **Export format**: the export is a single human-readable file in a widely supported open
  format, with its structure documented in the project docs. The exact format is chosen in the
  plan.
- **Support contact**: About links to a support address or page, supplied by the project owner
  before release.
- **Privacy policy**: a privacy policy is written and hosted before release. Writing it is outside
  this feature.
- **Languages**: the first release is in English, but every screen is built to support
  translation and right-to-left layouts.
- **Mid-range device**: means a phone around three years old at release time on each platform.
- **Product analytics and experiments**: product analytics, feature flags and A/B experiments
  (provider: PostHog) are a future release. This feature's privacy settings cover only crash
  reports and technical-health diagnostics.
- **Exports for other apps**: a one-way "Export links for other apps" option (Atom feed, Netscape
  bookmarks HTML, CSV) is a later feature. The full export in this feature stays JSON, because
  feed and bookmark formats can't hold playlists, progress, engagement history or settings.
- **Opening through a share action or link**: MeTime can't receive shares or links until the
  capture feature ships. The related edge case is verified by that feature.

## Constitution Check

How this feature's requirements meet the constitution (v1.5.0). The plan's
[Constitution Check](./plan.md#constitution-check) covers the technical design.

| Principle | How the spec complies |
|-----------|-----------------------|
| I. Local-First, Account-Optional | FR-002, FR-008, SC-002: no account or network needed; the device library is the source of truth |
| II. Effortless, Lossless Capture | Not in scope; FR-011 makes the library ready to hold every kind of item |
| III. Privacy & User Data Ownership | FR-016, FR-020, FR-022–FR-025, SC-008: on-by-default crash reports and diagnostics that can be turned off, export without local file locations, full erase, nothing sent with both turned off |
| IV. Cross-Platform Parity | FR-001: same features on iOS and Android, phones and tablets |
| V. Test-First for Core Logic | Every user story has independent tests; FR-009 and SC-005 require loss-free upgrades |
| VI. Private, Honest Insights | Not in scope; Insights shows only its empty state |
| VII. Contract-First Sync API | Not in scope (no server in this feature); the export format is documented (FR-020) |
| VIII. Separation of Concerns | Design-level; covered by the plan |
| IX. Traceability & Testability | Requirements have IDs, and success criteria are measurable |
| X. Security by Design | FR-025: no personal data in diagnostics; FR-007: no permissions requested up front |
| XI. Explicit Error Handling | FR-010, FR-021, FR-023, FR-026 and edge cases: honest messages, no silent failures |
| Platform & Data: User Experience | User Story 2, FR-012–FR-015d, Design Direction, SC-009–SC-010 |
| Platform & Data: Accessibility | FR-014, FR-015c, SC-004 |
| Platform & Data: Data durability | FR-009, FR-010, SC-005 |
