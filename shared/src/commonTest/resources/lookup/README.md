# Lookup fixtures (feature 003, T003)

Saved responses for `DetailsParserTest` (research.md R6). Never fetched by tests: tests are
offline and deterministic (Constitution IX).

| File | Origin | Captured |
|------|--------|----------|
| `youtube-oembed.json` | `https://www.youtube.com/oembed?url=…watch?v=dQw4w9WgXcQ&format=json` | 2026-11-30 |
| `tiktok-oembed.json` | `https://www.tiktok.com/oembed?url=…/@scout2015/video/6718335390845095173` (TikTok's documentation example) | 2026-11-30 |
| `spotify-oembed.json` | `https://open.spotify.com/oembed?url=…/episode/7makk4oTQel546B0PZlDM5` | 2026-11-30 |
| `x-syndication.json` | `https://cdn.syndication.twimg.com/tweet-result?id=20&lang=en` (X's own embed data for its first public post) | 2026-11-30 |
| `instagram-embed.html` | `https://www.instagram.com/p/CUbHfhpswxt/embed/captioned/` (public post) | 2026-11-30 |
| `facebook-embed.html` | `https://www.facebook.com/plugins/post.php?href=…` (returned only a generic image for this post: the "nothing usable" case) | 2026-11-30 |
| `threads-embed.html` | `https://www.threads.com/@zuck/post/C8H5FiCtESk/embed` (text-only public post) | 2026-11-30 |
| `facebook-reel-playable-embed.html` | Hand-written in the shape of `plugins/video.php` for a reel the player shows: a `<video>` element, and the hidden "Video unavailable" template every working player page also carries (seen 2026-12-10) | 2026-12-10 |
| `facebook-reel-not-embeddable.html` | Hand-written in the shape of `https://www.facebook.com/plugins/video.php?href=…` for a public reel whose owner's content can't be embedded (Facebook's "Unavailable" notice, no video) | 2026-12-10 |
| `facebook-group-post-page.html`, `facebook-post-page-without-title.html`, `facebook-login-page.html` | Hand-written in the shape of a public group post's own page, a post with no headline, and the `m.facebook.com` login page, fetched without signing in (text invented) | 2026-12-09 |
| `article.html`, `article-no-wordcount.html`, `page-og-only.html`, `page-latin1.html`, `hostile.html` | Hand-written | 2026-11-30 |

The source responses are public content from public accounts, saved as served (picture addresses
are the sources' own signed CDN links), except that the logged-out session identifiers in the Meta
embed pages (`machine_id`, `device_id`, `csrf_token`, `hsi`, form tokens) are replaced with
`REDACTED`. Replace them from the app matrix (T101) when a source
changes its format; add new shapes rather than editing old ones.
