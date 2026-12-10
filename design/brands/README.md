# Brand logos

The brands' own logos, shown beside a card's title for items from that brand (spec 002, update
2026-12-10). Full colour, never tinted. `scripts/build-brand-icons.py` re-draws each at 24 x 24 from
the official pack below (only scale and position change), then `scripts/convert-illustrations.py`
generates both apps' assets. The packs aren't committed.

| File | Source | Pack |
|------|--------|------|
| facebook.svg | Meta brand resources, Facebook logo | Facebook-Brand-Asset-Pack.zip, Primary Logo |
| instagram.png | Meta brand resources, Instagram | IG_brand_asset_pack_2023.zip, Gradient Glyph (a picture: its gradient is a bitmap) |
| threads.svg | Meta brand resources, Threads | Threads-Brand-Resource-Center.zip, logo, drawn white on the black tile |
| x.svg | X brand toolkit | x-logo.zip, logo.svg, white on the black tile |
| tiktok.svg | TikTok developer logo pack | TikTok_Icon_Black.ai (colour icon page), on the black tile |
| youtube.svg | YouTube brand resources | youtube-icon.zip, Digital, Red |
| spotify.svg | Spotify design guidelines | 2024-spotify-logo-icon.zip, Primary_Logo_Green_RGB.svg, 21 across on the black tile |
| rss.svg | Feed icon, Mozilla Foundation, via Wikimedia Commons File:Feed-icon.svg | MPL 1.1 / GPL / LGPL |

Release checks for these logos are in `docs/roadmap.md` ("Brand logos on cards").
