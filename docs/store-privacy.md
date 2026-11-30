# Store privacy declarations

The answers for Apple's App Privacy labels and Google Play's Data safety form, and how they map
onto the app (T086). Review this before every release that changes what the app collects or
which SDKs it includes. The iOS privacy manifest, `iosApp/MeTime/PrivacyInfo.xcprivacy`, must
agree with it.

## What leaves the device

Crash reports and usage diagnostics, which are **on by default**; the user can turn either off in
Settings → Privacy, at the end of Settings (FR-016, FR-024, SC-008, Constitution III v2.0). With
both off, nothing leaves the device except requests needed for app functionality (Constitution III
v2.1): the Library loads each item's picture from that item's own address, only for items on or
near the screen, with no cookies, referrer or identifiers. MeTime receives none of this:
each request goes straight from the device to the host the picture comes from, so for the App
Store and Google Play declarations it isn't data collected by MeTime or its partners (Constitution
III lists such requests in the declarations only where they count as collection). The privacy
policy still lists them.

| Setting (on by default; can be turned off) | Sent to | What | Why |
|--------------------------|---------|------|-----|
| Crash reports | Sentry (sentry.io, US region; organisation `yasser-jf`) | Crash and unhandled-error reports: stack trace, device model, OS version, app version, a random per-install ID | Find and fix crashes |
| Usage diagnostics | Sentry | Handled errors and performance timings (launch, screen load), with the same device details and ID | Find problems and check launch speed (SC-001) |

Never sent (FR-025, scrubbed on the device and again by Sentry's server-side scrubbing): library
contents, titles, URLs, notes, file names, paths, email addresses, account IDs, IP address, user
IDs. The install ID is random, isn't derived from the device, and is deleted when both options are
turned off and by Erase all data.

## Privacy policy text: Library pictures

To publish with the privacy policy (Constitution III v2.1, feature 002 T049; CLAUDE.md release
item in CLEANUP.md):

> **Pictures in your Library.** To show a picture for something you saved, MeTime downloads it
> straight from the address that item gave for its picture (for example, a video's thumbnail from
> the video site, which may send the request on to its own picture servers), only while that item is on or near your screen. The request carries no cookies,
> no account or device identifier and nothing about the rest of your library, and MeTime receives
> none of it. The site you saved from can see that a device at your internet address asked for that
> picture, as it would if you opened the link. Downloaded pictures are kept on your device (up to
> about 100 MB), are counted in Settings → Storage, are deleted by Erase all data, and are never
> included in backups.

## Apple App Privacy labels

- **Data used to track you**: none.
- **Data linked to you**: none.
- **Data not linked to you**: Diagnostics → **Crash data**, **Performance data**, **Other
  diagnostic data**. Collected by default; the user can turn collection off in Settings.
- Purpose for each: **App functionality**. Not used for analytics, advertising or tracking.

Privacy manifest (`PrivacyInfo.xcprivacy`):

- `NSPrivacyTracking` false, no tracking domains.
- Collected data types: crash data, performance data, other diagnostic data; not linked, not
  tracking, purpose app functionality.
- Required-reason APIs: disk space (`E174.1`, checking space before writing files), file
  timestamps (`C617.1`, the app's own files), user defaults (`CA92.1`, the app's own settings).
- Sentry is linked statically, so its own manifest isn't bundled; its declarations (user defaults,
  file timestamps and system boot time `35F9.1`) are merged into the app's manifest.

## Google Play Data safety

- **Does your app collect or share any of the required user data types?** Yes, collected (by
  default; users can turn it off in Settings).
- **Is all of the user data collected by your app encrypted in transit?** Yes (HTTPS to Sentry).
- **Do you provide a way for users to request that their data is deleted?** Yes: turning both
  options off deletes queued reports and the install ID; Erase all data removes everything on the
  device. Reports already received by Sentry expire under its retention period.
- **Data types collected**: App info and performance → **Crash logs**, **Diagnostics**, **Other
  app performance data**.
  - Collected, not shared. **Optional**: users can turn collection off in Settings (Play counts
    an opt-out the user controls as optional).
  - Not processed ephemerally. Purpose: **App functionality**.
- **Shared with third parties**: none. Sentry processes data on MeTime's behalf as a service
  provider, which Play doesn't count as sharing. Nothing is shared for advertising or marketing.
- The app requests the `INTERNET` permission only for these reports.

## Before release

- Replace the placeholder privacy policy and support links in `design/tokens.json`.
- Make sure the published privacy policy says the same as this page.
- Re-check this page if the Sentry region or organisation changes, or when PostHog (a later
  feature with its own opt-in) is added.
