# Contract: Embed pages and the player message bridge

**Feature**: [spec.md](../spec.md) | **Plan**: [plan.md](../plan.md)

How the generic `EmbedViewer` on each app hosts a page the core built, and the only messages it
accepts from it (FR-052). A new embeddable source implements this contract in the core; the
viewers don't change (research R1).

## The page

- Built by `SourceProfile.viewerFor(item)` as `EmbedPage.html`; loaded with
  `EmbedPage.baseUrl` (`https://<app id>`, the app identification YouTube requires, research R4)
  as its origin, which also becomes the YouTube player's `origin` parameter (iOS `loadHTMLString(_:baseURL:)`, Android
  `loadDataWithBaseURL(baseUrl, html, "text/html", "utf-8", null)`).
- Contains one inline script written by MeTime. A `Content-Security-Policy` meta tag limits MeTime's
  page itself: scripts only from YouTube's hosts (YouTube) or none (Facebook), frames from any
  `https:` address so the source's own frame redirects are never blocked. It never applies inside
  the player's frame, so the source's ads and resources load as the source intends (research R11).
  `EmbedPage.allowedHosts` documents the source's hosts; it isn't enforced elsewhere.
- Referrer: YouTube's page sends the app identification YouTube requires
  (`strict-origin-when-cross-origin`); Facebook's sends none (`no-referrer` on the page and the
  frame): its public plugin doesn't need it (FR-051).
- Every value inserted into the page (video id, start time, the Facebook post address) is escaped
  for its context (`EmbedHtml`, percent-encoding) and validated first (YouTube id regex; Facebook
  only post and video addresses on `facebook.com`, `www.` and `m.`; short, share and other links
  open in the in-app browser).

## Viewer rules (both apps)

| Rule | iOS (`WKWebView`) | Android (`WebView`) |
|------|-------------------|---------------------|
| Cookies and site data | Facebook: `WKWebsiteDataStore.nonPersistent()`. YouTube: `.default()`, cookies left as YouTube sets them (research R11) | Facebook: cookies off for this view. YouTube: cookies and third-party cookies accepted |
| Message channel | one `WKScriptMessageHandler` `metime`, main frame only (`frameInfo.isMainFrame` and origin == base URL) | `WebViewCompat.addWebMessageListener("metime", setOf(baseUrl))` |
| Top-level navigation | only the base page; anything else cancelled and handed on: YouTube → the YouTube app when installed, else the default browser (research R11); Facebook → the in-app browser. Subframe navigations and subresources are never filtered (ads, YouTube terms) | `shouldOverrideUrlLoading` (main frame only) same |
| New windows (`target=_blank`) | `createWebViewWith` returns nil, handed on as for top-level navigation | `onCreateWindow` same |
| File/content access | n/a | `allowFileAccess = false`, `allowContentAccess = false` |
| Picture in picture, background play | off (`allowsPictureInPictureMediaPlayback = false`, paused on background) | paused on `ON_STOP`, `onPause()` |
| Full screen | element full screen enabled | `onShowCustomView` |
| MeTime's controls | outside the player's area, never over it (YouTube terms) | same |
| On close | `about:blank`, then released | `loadUrl("about:blank")`, `destroy()` |

## Messages page → app

JSON object, at most 1 KB, sent as a string. Anything that doesn't parse, is larger, or has an
unknown `type` is dropped and counted (never logged with content).

| `type` | Fields | Meaning |
|--------|--------|---------|
| `ready` | `duration` (number ≥ 0, optional) | Player or post ready; `duration` 0 = live |
| `playing` | `position` (number ≥ 0) | Playback started or resumed |
| `paused` | `position` | Paused or buffering stopped |
| `position` | `position`, `duration` (optional) | Every 2 s while playing |
| `ended` | — | Played to the end |
| `error` | `kind`: `not_embeddable` \| `unavailable` \| `network` \| `other` | Can't show it here |

Numbers are seconds, finite, ≤ 86,400 × 7; anything else is dropped.

YouTube mapping: `onReady` → `ready`; `onStateChange` 1/2/0 → `playing`/`paused`/`ended`;
`onError` 101/150/152/153 → `not_embeddable`, 100 → `unavailable`, 2/5 → `other`. Facebook (research
R5, revised): the plugin frame's `load` → `ready`; no load within 8 s → `error` `unavailable`
(`network` when offline). MeTime can't tell whether Facebook showed the post, so the viewer always
offers MeTime's browser first.

## Commands app → page

The viewer calls only the functions the page defines on `window.metimePlayer` (named apart from
Android's injected `metime` message channel): `metimePlayer.play()` once the viewer is fully on
screen (autoplay only when visible, YouTube RMF), and `metimePlayer.pause()` when the app leaves
the foreground (FR-024). Nothing else is evaluated in the page.
