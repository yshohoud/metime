# Design reviews and usability tests

Templates for the human checks the automated tests can't make (T069). Copy a section, fill it in
and keep the filled copy here, newest first. Screenshots for each review come from the approved
baselines: `androidApp/src/test/screenshots/` and `iosApp/MeTimeTests/__Snapshots__/`.

Automated checks that run before any review (they must pass first):

- Contrast, labels, touch targets, Dynamic Type and clipping: `AccessibilityAuditUITests` (iOS),
  `AccessibilityTest` (Android), and `ContentColorEngineTest` for every generated palette.
- Layout at the largest text size, right to left, light and dark, phone and tablet: the
  screenshot and snapshot tests.

---

## SC-009 design review: native and distinctive

**Pass**: every screen is judged both *native to its platform* and *visually distinctive* (not a
default system look) by the project owner **and** at least two test users.

Reference apps (spec, Design Direction), open side by side during the review:

| iOS / iPadOS | Android |
|--------------|---------|
| Flighty | Pixel Weather |
| Gentler Streak | Pocket Casts |
| Apple Music (Now Playing, album view) | Spotify (Wrapped recap only) |

- **Date**:
- **Build**: (version, commit)
- **Devices**: (for example iPhone 17, iPad Pro 11", Pixel 9, Pixel Tablet)
- **Reviewers**: project owner; test user 1; test user 2

| Screen | Platform | Native? (owner / user 1 / user 2) | Distinctive? (owner / user 1 / user 2) | Notes |
|--------|----------|-----------------------------------|----------------------------------------|-------|
| Library (empty) | iOS | | | |
| Playlists (empty) | iOS | | | |
| Insights (empty) | iOS | | | |
| Settings | iOS | | | |
| Startup messages (repairing, couldn't start, needs space, migration failed, low storage) | iOS | | | |
| Library (empty) | Android | | | |
| Playlists (empty) | Android | | | |
| Insights (empty) | Android | | | |
| Settings | Android | | | |
| Startup messages | Android | | | |

**Verdict**: pass / fail. **Follow-ups**: (task IDs)

---

## SC-010 look-and-feel words

**Pass**: at least 80% of test users describe the look with positive, distinctive words (for
example "beautiful", "warm", "fun") rather than neutral ones ("plain", "standard").

Ask, after two minutes of free use and before any other question: *"Describe how the app looks
in a few words."* Write the words down exactly; don't prompt or suggest.

- **Date**:
- **Build**:

| Participant | Platform | Words used (verbatim) | Positive and distinctive? |
|-------------|----------|-----------------------|---------------------------|
| P1 | | | |
| P2 | | | |
| P3 | | | |
| P4 | | | |
| P5 | | | |

**Share positive and distinctive**: _ / _ = _ %. **Verdict**: pass if ≥ 80%.

---

## SC-003 first-time user test (quickstart.md, scenario 4a)

**Pass**: at least 90% of people who have never seen MeTime find **every** main area (Library,
Playlists, Insights, Settings) within 10 seconds each, without help.

Start each person on a fresh install at the Library. Say: *"Find Playlists"* and time until
they're on it; then Insights, then Settings, then back to Library. Don't help; stop the clock at
30 seconds.

- **Date**:
- **Build**:
- **Devices**:

| Participant | Platform / device | Playlists (s) | Insights (s) | Settings (s) | Library (s) | All within 10 s? |
|-------------|-------------------|---------------|--------------|--------------|-------------|------------------|
| P1 | | | | | | |
| P2 | | | | | | |
| P3 | | | | | | |
| P4 | | | | | | |
| P5 | | | | | | |

**Share finding every area within 10 s**: _ / _ = _ %. **Verdict**: pass if ≥ 90%.

Participants are recorded by number only; don't write down names or contact details here.

## Feature 002: Library screen (T051, SC-003, SC-006)

**Automated (2026-11-29):**

- Every quickstart scenario has automated coverage on both platforms: newest first, card details and
  spoken label order, unavailable items, empty state, keeping the place, live updates, load errors,
  pictures (own address only, no identifiers, size limit, offline, erase), no-network walks,
  accessibility audits and checks, one column on phones and several on tablets.
- Android screenshots: `androidApp/src/test/screenshots/library_cards_*.png` (light, dark, font
  scale 2.0, right-to-left, phone, tablet). iOS snapshots: `library-cards-*` (recorded on CI with
  `record_snapshots`).
- Changes from the review of the screenshots: in dark mode the placeholder behind the kind's glyph
  uses the vivid (light-palette) colour, like artwork, instead of the pale dark-mode primary; at
  accessibility text sizes titles wrap fully instead of stopping at three lines (the audit reported
  them as clipped).

**Still to do with people (not automatable):**

- [ ] SC-006 design review against the Design references (YouTube, Apple Podcasts/Pocket Casts,
  Pocket, Apple TV/Netflix) and feature 001's references, on a phone and a tablet, light and dark:
  familiar, native to each platform, distinctive. Record the verdict and any changes here.
- [ ] SC-003 recognition test: 90 % of test users tell, for 5 items each, what kind it is, where it
  came from and whether they've started it, within 5 seconds per item.
- [ ] Walk quickstart.md §1–§4 by hand on a real phone and tablet on both platforms.

