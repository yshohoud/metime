# Contract: Details lookup requests (network)

**Feature**: [spec.md](../spec.md) | **Plan**: [plan.md](../plan.md) | **Research**: R6, R7

The only requests this feature makes. They are "needed for app functionality" under
Constitution III v2.2.0 and must match this contract exactly; the no-network tests check that
nothing else is requested (FR-019, FR-020, SC-007). A new review invariant (21) mirrors it.

## Where

Steps in order (research R6); each fills only what earlier ones didn't.

| Step | Source | Request | Max bytes |
|------|--------|---------|-----------|
| 1 | any | none: the preview the sharing app handed over (research R6a) | n/a |
| 2 | YouTube | `GET https://www.youtube.com/oembed?url=<item url>&format=json` | 256 KB |
| 2 | TikTok | `GET https://www.tiktok.com/oembed?url=<item url>` | 256 KB |
| 2 | Spotify | `GET https://open.spotify.com/oembed?url=<item url>` | 256 KB |
| 2 | Instagram | `GET https://www.instagram.com/{p\|reel}/<code>/embed/captioned/` | 1 MB |
| 2 | Facebook | `GET https://www.facebook.com/plugins/{post\|video}.php?href=<item url>` | 1 MB |
| 2 | X | `GET https://cdn.syndication.twimg.com/tweet-result?id=<id>&token=<derived>&lang=<lang>` | 256 KB |
| 2 | Threads | `GET https://www.threads.com/@<user>/post/<code>/embed` | 1 MB |
| 3 | any, iOS only | `LPMetadataProvider.startFetchingMetadata(for: <item url>)`, 10 s timeout | system |
| 4 | everything | `GET <item url>` (once for Instagram, Facebook, X, Threads) | 2 MB |
| — | every source | `GET <picture address>` once, by the lookup, right after the details are found, to keep the picture (FR-015b) | 5 MB |
| — | items whose picture isn't kept yet (including items from before this feature) | `GET <picture address>` by the Library's picture loader, for cards on or near the screen (invariant 20); the bytes are then kept (FR-015b) | 5 MB |

`<item url>` is the item's saved link. `http` links are requested as `https`; only if that fails
to connect is the `http` address used, and then no redirect to another host is followed. The
step 2 embed addresses are undocumented; they are confirmed by fixtures and the app matrix before
each release that touches sharing.

## How

- Headers: `User-Agent: MeTime/<app version>`, `Accept: text/html,application/xhtml+xml;q=0.9,
  application/json;q=0.8`, `Accept-Language: <device languages>` (so titles come in the user's
  language; no other headers). No `Cookie`, `Referer`, `If-*`, `Range`, authentication or
  install/account identifier. Cookie storage and the HTTP cache are disabled for these requests.
- Redirects: at most 5, `https` only (except the `http` fallback above), never to a non-public
  address (localhost, private and link-local ranges) in release builds.
- Limits: 10 s overall timeout; the body is read until the max bytes and then the connection is
  closed (`truncated = true`); a `Content-Type` that isn't text or JSON stops at the headers
  (`NotText`).
- When: only while the device has a connection; never for items marked as deleted; never for
  local-folder items.
- Step 3 (iOS): MeTime passes only the item's link to the system service; it can't add or remove
  headers there. It runs in the app process, never in the extension.
- Kept pictures are downloaded under the same header, redirect and size rules as invariant 20,
  decoded with a pixel limit, resized and re-encoded before they're stored; on iOS a background
  wake-up continues the download in the same background session.
- iOS background first attempt: step 2 and step 4 requests and the kept-picture download, via a
  background `URLSession` download task with the same headers, cookie and cache settings. Links
  ending in a known media or document extension aren't sent to the background session; the task
  declares its expected size; the downloaded file is checked against the max bytes and expected
  type before it's parsed, and deleted unread if it fails (research R7).

## What's done with the answer

Parsed in the core only (`DetailsParser`), validated before it's kept (FR-018), and never used to
change the item's saved link. The final address after redirects is used only to compute the
identity key for duplicates and to resolve relative picture addresses. Response bodies are not
stored.

An item's own page (step 4) is read by the general page parser (`GeneralPage`), Open Graph first:

- Title: `og:title`, then `twitter:title`, then `<title>`, then the first `<h1>`, and last the first
  line of `og:description` or `description` (at most 120 characters, cut between words).
- A site's own name is removed from the end of a title ("Slow mornings | Example Blog"), and a
  title that is only the site's name is skipped.
- Picture: `og:image`, then `twitter:image`.

Site readers adjust the result. TikTok's page data names its videos. A Facebook post's page is
fetched on `www.facebook.com` (mobile links get a login page) with "Facebook" as the site's name.
Facebook's login page never names an item, and neither do the pages of Instagram, X and Threads
(login walls). Facebook items saved before this, still named by their link, are looked up once
more (2026-12-09).

Facebook also says what a signed-out visitor gets (2026-12-10, `content_item.visibility` and
`embeddable`). Step 2: a player page with a video or a post is embeddable, and so public; one with
only Facebook's notice (a video "owned by someone else", a post "no longer available") is not
embeddable, and says nothing about who can see it. Step 4: a post page with details is public; a
login page, or Facebook's sign-up texts at the post's address, mean private; a redirect to the home
page leaves it unknown. Neither finding alone ends an attempt that found nothing else, so a failed
page is still retried. Facebook items saved before this are looked up once more.

Facebook puts what it knows before a post's own words: counts on a reel or video ("48K views · 91K
reactions | I'm 59…"), the group's name on a group post. Everything up to and including the first
" | " is dropped from Facebook titles, from the page and from iOS's system preview, unless nothing
or only "Facebook" follows. A post whose own words contain " | " loses what comes before it too
(accepted, 2026-12-10). Titles saved before this are trimmed once,
on the device, without fetching anything (2026-12-10).

## Logging and diagnostics

Logs record the item's source key, the attempt number, the outcome kind and the duration, never
the link, final address, title or response (FR-021, invariant 9).
