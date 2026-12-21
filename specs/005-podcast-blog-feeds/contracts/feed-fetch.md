# Contract: Feed requests (network)

**Feature**: [spec.md](../spec.md) | **Plan**: [plan.md](../plan.md) | **Research**: R3–R6, R9, R11, R13

Every request this feature adds. Each is "needed for app functionality" or "content the user
opens" (Constitution III v2.3.0/2.4.0). The no-network tests check that nothing else is requested.
Review invariant 23 (new) mirrors this contract.

## Where

| # | When | Request | Max bytes | Made by |
|---|------|---------|-----------|---------|
| F1 | A show is added, its screen opens, the user pulls to refresh, or it's on or near the screen in the Library and last checked > 4 h ago (R11) | `GET <feed url>` with conditional headers | 20 MB | app fetcher, planned by the core |
| F2 | "Add item" with an address that turned out to be an HTML page (never for a post, video or episode of a known app, which is saved without a request) | the same `GET` as F1 (the page is parsed for `<link rel="alternate">` feeds) | 2 MB | app fetcher |
| F3 | An Apple Podcasts show link is waiting to become a show (R6) | `GET https://itunes.apple.com/lookup?id=<digits>&entity=podcast` | 256 KB | app fetcher |
| F4 | After a successful F1 that found show artwork not yet kept | `GET <artwork url>` once, kept as the item's picture (feature 003 FR-015b rules) | 5 MB | lookup picture keeper |
| F5 | An episode row with its own artwork is on or near the screen | `GET <episode artwork url>` (picture loader, invariant 20 rules, not kept) | 5 MB | picture loader |
| F6 | The user plays an episode | the player streams `<media url>` (range requests as the platform player makes them) until the episode stops or another starts | stream | AVPlayer / Media3 |
| F7 | The user opens a post or show notes in the reader | the reader web view loads the `https` pictures in the sanitised content (CSP `img-src https:` only) | system | reader web view |
| F8 | Any of F1, F6 got `401` with a challenge from the feed's own host and the show has credentials | the same request once more with `Authorization` (R5) | as the request | fetcher / player |

## How (F1–F5, F8 by the fetcher)

- `https` only. `http` addresses are upgraded before the first request; there's no http fallback
  (R4). Redirects: at most 5, `https` only, never to a non-public address in release builds
  (same rule as 003's lookups).
- Headers: `User-Agent: MeTime/<version>`; `Accept: application/rss+xml, application/atom+xml,
  application/xml;q=0.9, text/xml;q=0.9, text/html;q=0.5` (F1/F2) or `application/json` (F3);
  `Accept-Language: <device languages>`; `If-None-Match` / `If-Modified-Since` from the show's last
  `200` (F1 only); `Authorization` only as F8 allows. No cookies (storage off), no cache, no
  `Referer`, no install or account identifier.
- Limits: 30 s overall for F1/F2, 10 s for F3–F5; bodies read to the cap and then closed
  (`truncated = true` makes the core treat the read as `too_large`, keeping everything known).
- Credentials (F8): sent only when the response's final host equals the host stored with the
  credentials, over https, in answer to a `WWW-Authenticate: Basic` or `Digest` challenge; one retry
  per request; a second `401` is `sign_in_failed`. The core builds the header; the fetcher never
  sees the password except inside that header value, and never logs headers.
- Returned to the core: final URL, status, `Content-Type`, `ETag`, `Last-Modified`,
  `WWW-Authenticate` (F1/F2/F8 only), whether a redirect was permanent, the bytes and `truncated`.

## How (F6 by the player, F7 by the reader)

- F6: only after the user taps play; stops when playback stops or another episode starts; nothing
  preloaded for the next episode. `http` media addresses are upgraded to `https`. Credentials only
  under the F8 rule, through the player's authentication challenge (R9), only for the feed's host.
  No cookies are set or read by MeTime; the players' own HTTP stacks run with cookie storage off.
- F7: only after the user opens the post; JavaScript off; non-persistent storage; `no-referrer`;
  CSP `default-src 'none'; img-src https:; style-src 'unsafe-inline'`; navigation is intercepted
  (links open in the in-app browser).

## Never

- No request for a show in the background or while MeTime isn't open.
- No request for a deleted show.
- No feed address, title, episode or credential in logs, diagnostics or crash reports; failures are
  logged by outcome and counts only (for example `feed check: not_modified`).
