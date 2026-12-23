# Store privacy declarations

The answers for Apple's App Privacy labels and Google Play's Data safety form, and how they map
onto the app (T086). Review this before every release that changes what the app collects or
which SDKs it includes. The iOS privacy manifest, `iosApp/MeTime/PrivacyInfo.xcprivacy`, must
agree with it.

## What leaves the device

Crash reports and usage diagnostics, which are **on by default**; the user can turn either off in
Settings → Privacy, at the end of Settings (FR-016, FR-024, SC-008, Constitution III v2.0). With
both off, nothing leaves the device except requests needed for app functionality (Constitution III
v2.1 and v2.2): the Library loads each item's picture from that item's own address, only for
items on or near the screen, and the player loads the playing episode's artwork the same way for the
lock screen; and when you share something to MeTime, it looks up that item's
details (title, picture, length) from the item's own site or that site's public embed or oEmbed
address, and on iOS through the system's link-preview service (feature 003, contracts/details-
lookup.md). All of these carry no cookies, referrer or identifiers, and MeTime receives none of
them: each request goes straight from the device to the site the item comes from, so for the App
Store and Google Play declarations it isn't data collected by MeTime or its partners (Constitution
III lists such requests in the declarations only where they count as collection). The privacy
policy still lists them. The app the item was shared from, when known, is stored only in the
library on the device, like the rest of it (feature 003 FR-027c).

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

> **Pictures in your Library.** To show a picture for something you saved, Me Time downloads it
> straight from the address that item gave for its picture (for example, a video's thumbnail from
> the video site, which may send the request on to its own picture servers), only while that item is on or near your screen. The request carries no cookies,
> no account or device identifier and nothing about the rest of your library, and Me Time receives
> none of it. The site you saved from can see that a device at your internet address asked for that
> picture, as it would if you opened the link. Downloaded pictures are kept on your device (up to
> about 100 MB), are counted in Settings → Storage, are deleted by Erase all data, and are never
> included in backups.

## Privacy policy text: Saving from other apps

To publish with the privacy policy (Constitution III v2.2, feature 003 T102):

> **Sharing to Me Time.** When you share a link to Me Time from another app, Me Time saves it on your
> device, with any text you shared and, when your device says or the link shows it, the app you
> shared from. To fill in the item's title, picture and length, Me Time then asks the item's own
> site for them: the site's public page or its public embed or preview address (for example
> YouTube's or TikTok's), and on iPhone and iPad also Apple's link-preview service. If your device
> is offline, it asks later, when you're back online. These requests carry no cookies, no account or
> device identifier and nothing about the rest of your library, and Me Time receives none of them;
> the site can see that a device at your internet address asked about that item, as it would if you
> opened the link. The picture is kept on your device with the item. Deleted items are hidden at
> once; their viewing history is kept on your device for your statistics and is in your export
> without their titles or links. Erase all data removes everything.

## Privacy policy text: Opening items (feature 004)

To publish with the privacy policy (Constitution III v2.3.0 "Content the user opens", FR-054,
T064, T075). MeTime's terms of use must also say that using MeTime means agreeing to YouTube's
Terms of Service (YouTube Developer Policies III.A.1; release TODO in `docs/roadmap.md`).

> **Opening items.** Nothing is loaded from an item's site until you open it. When you open a
> link, it shows in your device's own in-app browser (Safari on iPhone and iPad, your browser on
> Android); that browser keeps its own cookies and sign-ins, which Me Time never sees.
>
> **Opening in other apps.** When an item comes from an app you have installed (for example
> YouTube, Facebook or Instagram), Me Time opens it in that app, where that app's own account,
> terms and privacy policy apply. Me Time gives that app only the item's address. You can turn
> this off in Settings ("Open items in their apps") to open items in Me Time instead.
>
> **YouTube.** Me Time uses YouTube API Services to play YouTube videos in the app. By playing
> them you agree to the YouTube Terms of Service (https://www.youtube.com/t/terms); Google's
> Privacy Policy (https://policies.google.com/privacy) applies to what YouTube's player
> collects. When you play a video, Me Time loads YouTube's player from YouTube and tells it which
> app is asking (Me Time's app ID), as YouTube requires; it never tells YouTube who you are. The
> player is YouTube's: it may show ads and set YouTube's own cookies and storage on your device,
> which Erase all data removes. Me Time keeps your place in each video and its length on your
> device to resume it; what YouTube's player reported is cleared 30 days after it last reported.
>
> **Facebook.** Facebook posts show through Facebook's public embed, without your Facebook
> sign-in and without keeping cookies; if a post can't be shown that way, you can open it in the
> in-app browser, where you can sign in to Facebook yourself, or in the Facebook app.

Declarations: opening content goes straight from the device to the site the user chose, so it
isn't collection by MeTime; YouTube's player is a third-party service the user plays content
through, listed in the privacy policy as above.

## Privacy policy text: Album covers (feature 007)

To publish with the privacy policy (Constitution III 2.5.0, "Album covers for local music"; spec 007
FR-014a, research R14):

> **Album covers.** When an album you add from your own folders has no cover, or only a small one,
> Me Time looks one up online: it searches Wikidata (wikidata.org) using only the album's title and
> artist as written in its files, and downloads the cover from the Cover Art Archive
> (coverartarchive.org, served by the Internet Archive). If there's no cover, it looks for the
> artist's photo on Wikidata and Wikimedia Commons (commons.wikimedia.org) using the artist's name.
> When no artist or several artists have that name, it also uses the album's title and up to three of
> its song titles to tell who the artist is. Nothing else is sent: no file or folder
> names, no other albums, nothing about you or your device beyond Me Time's name and version and a
> public Me Time contact address, which these services ask apps to include. Each album is looked up
> once; it's looked up again only if you add its folder again, or after an update that finds covers
> better. You can turn this off in Settings → Music → Find album covers online. Covers found are kept
> on your device with the album and deleted by Erase all data.

## Privacy policy text: Podcasts and blogs (feature 005)

To publish with the privacy policy (Constitution III, feature 005 research R13):

> **Podcasts and blogs.** When you follow a podcast or blog, Me Time reads its feed from the
> address you gave, straight from your device: when you open the show, when you pull to refresh,
> and when the Library shows it and it hasn't been checked for four hours, only while Me Time is
> open. It loads the show's picture, episode pictures on screen, an episode's file when you play
> it, and the pictures in a post when you open it. If you share an Apple Podcasts link, Me Time asks
> Apple's public podcast directory for that show's feed address, sending only the show's number.
> If a feed needs a username and password, they're kept in your device's secure storage, on this
> device only (not in backups, exports or iCloud), and are sent only to that feed's own site when
> it asks for them. None of these requests carries cookies or an account or device identifier, and
> Me Time receives none of them; each site can see that a device at your internet address asked,
> as it would if you visited it. What you follow, play and read stays in your library on your
> device; Erase all data removes it and every stored sign-in.

## Apple App Privacy labels

- **Data used to track you**: none.
- **Data linked to you**: none.
- **Data not linked to you**: Diagnostics → **Crash data**, **Performance data**, **Other
  diagnostic data**. Collected by default; the user can turn collection off in Settings.
- Purpose for each: **App functionality**. Not used for analytics, advertising or tracking.
- **Album covers online (feature 007): not declared today, declare before it ships on iOS.** iOS
  doesn't run the lookup yet, so today's answers stand. Once it does, the answer is **collected**:
  Apple's App Privacy Details page (read 2026-12-22) defines "collect" as transmitting data off the
  device "in a way that allows you and/or your third-party partners to access it for a period
  longer than what is necessary to service the transmitted request in real time". The album and
  artist names go to Wikidata (Wikimedia) and the Cover Art Archive / Internet Archive, which keep
  server request logs under their own policies, so the data outlives the request. None of the
  optional-disclosure exceptions applies: the lookup runs automatically after each scan (part of
  the app's functionality, not an infrequent submission the user makes each time). Declare:
  User Content → **Other User Content** (album and artist names from the user's own files; Apple
  has no files category), **Not linked to you** (no identifiers, nothing ties a request to a user or
  install), **not used for tracking**, purpose **App functionality**. Add it to the privacy
  manifest's collected data types with the same answers.

Privacy manifest (`PrivacyInfo.xcprivacy`):

- `NSPrivacyTracking` false, no tracking domains.
- Collected data types: crash data, performance data, other diagnostic data; not linked, not
  tracking, purpose app functionality.
- Required-reason APIs: disk space (`E174.1`, checking space before writing files), file
  timestamps (`C617.1`, the app's own files), user defaults (`CA92.1`, the app's own settings).
- Sentry is linked statically, so its own manifest isn't bundled; its declarations (user defaults,
  file timestamps and system boot time `35F9.1`) are merged into the app's manifest.
- The Share Extension has its own manifest (`iosApp/MeTimeShare/PrivacyInfo.xcprivacy`, feature
  003): no tracking, no collected data, and the shared core's disk space (`E174.1`) and file
  timestamp (`C617.1`) reasons. It doesn't link Sentry.

## Google Play Data safety

- **Does your app collect or share any of the required user data types?** Yes, collected (by
  default; users can turn it off in Settings).
- **Is all of the user data collected by your app encrypted in transit?** Yes (HTTPS to Sentry,
  Wikidata and the Cover Art Archive / Internet Archive).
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
- The app requests the `INTERNET` permission for these reports and for requests needed for app
  functionality: Library pictures and, since feature 003, details lookups for shared items (no
  identifiers; not collection). Nothing new is collected or shared, so the Data safety answers
  don't change. Share-to-save itself sends nothing anywhere: the share is saved on the device.
- **Feature 007 (music albums) changes the answers** once its album cover lookup ships (release
  builds don't run it until MetaBrainz confirms, constitution 2.6.0). Play counts any transmission
  off the device as collection, "irrespective of whether data is transmitted to you or a
  third-party server", and a transfer to a third party that isn't MeTime's service provider as
  sharing (Data safety help, read 2026-12-22). The lookup sends the album's title and artist from
  the files' tags to Wikidata's search, and asks the Cover Art Archive (served by the Internet
  Archive) for the cover of what it found. Neither works on MeTime's behalf, and the lookup runs on
  its own after scans, not as an action the user takes each time, so neither exemption applies.
  Declare:
  - Data type **Files and docs** ("information about their files or documents"): album and artist
    names from the files' tags. **Collected** and **shared** (Wikidata; the Cover Art Archive and
    Internet Archive).
  - **Processed ephemerally**: yes. MeTime keeps nothing off the device; the services answer the
    request in real time (their own server logs are theirs).
  - **Optional**: the user can turn "Find album covers online" off in Settings.
  - Purpose: **App functionality** (collected and shared). Not used for analytics, advertising or
    marketing, and not linked to any identity (no identifiers are sent).
- Feature 005 (podcasts and blogs) adds requests of the same kind: feeds, show and episode
  artwork, episode files, post pictures and Apple's public podcast lookup, each straight to the
  site, with no identifiers; feed sign-ins stay in the device's secure storage. Nothing is
  collected or shared by MeTime, so the App Privacy and Data safety answers don't change, and the
  privacy manifest needs no new reason (the Keychain and media playback aren't required-reason
  APIs).

## Before release

- Replace the placeholder privacy policy and support links in `design/tokens.json`.
- Make sure the published privacy policy says the same as this page.
- Re-check this page if the Sentry region or organisation changes, or when PostHog (a later
  feature with its own opt-in) is added.
