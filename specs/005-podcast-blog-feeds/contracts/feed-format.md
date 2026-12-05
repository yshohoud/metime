# Contract: Reading RSS and Atom feeds

**Feature**: [spec.md](../spec.md) | **Plan**: [plan.md](../plan.md) | **Research**: R2, R7, R10

How `FeedParser` maps a feed to a `ParsedFeed` ([data-model.md](../data-model.md)). The same input
gives the same output on both platforms; `FeedParserTest` pins every row below with recorded
fixtures in `shared/src/commonTest/resources/feeds/`.

## Recognising the document

| Root element | Format |
|--------------|--------|
| `<rss version="2.0">` (also 0.91/0.92) with `<channel>` | RSS 2.0 |
| `<feed xmlns="http://www.w3.org/2005/Atom">` | Atom 1.0 |
| `<rdf:RDF>` with RSS 1.0 namespace | RSS 1.0 (mapped like RSS 2.0) |
| HTML (`<html>`) | not a feed: look for `<link rel="alternate" type="application/rss+xml\|application/atom+xml" href>` (F2) |
| anything else | `not_a_feed` |

Parsing: streaming pull reader, UTF-8 default, honour the XML declaration's encoding
(UTF-8/UTF-16/ISO-8859-1/Windows-1252), no DTD, no external entities, the five built-in entities
and numeric references only (HTML named entities such as `&nbsp;` inside text are mapped from a
fixed table). Malformed XML after at least one complete item is accepted up to that point.

## Show fields

| Field | RSS 2.0 (first present wins) | Atom 1.0 |
|-------|------------------------------|----------|
| title | `channel/title`, `itunes:title` | `feed/title` |
| author | `itunes:author`, `channel/managingEditor`, `dc:creator` | `feed/author/name` |
| description | `itunes:summary`, `channel/description` (sanitised) | `feed/subtitle` |
| web page | `channel/link` | `link[rel=alternate]` (or no `rel`) |
| artwork | `itunes:image@href`, `channel/image/url`, `media:thumbnail@url` | `feed/logo`, `feed/icon` |
| moved | `itunes:new-feed-url` | — |
| type | **podcast** if at least one of the newest 20 items has playable media (below), else **blog** | same |

## Item fields

| Field | RSS 2.0 | Atom 1.0 |
|-------|---------|----------|
| key | `guid`, else `enclosure@url`, else `link`, else hash | `id`, else `link[rel=enclosure]@href`, else `link[rel=alternate]`, else hash |
| title | `title`, `itunes:title` | `title` (text/html → plain text) |
| content (full) | `content:encoded` | `content` (type text/html/xhtml; `src` ignored) |
| content (summary) | `description`, `itunes:summary` | `summary` |
| date | `pubDate`, `dc:date` | `published`, else `updated` |
| length | `itunes:duration` | `media:content@duration` |
| media | `enclosure@url/@type/@length`, else `media:content@url/@type` (largest audio, else video) | `link[rel=enclosure]@href/@type` |
| web page | `link`, else `guid` when `isPermaLink` isn't `false` and it's http(s) | `link[rel=alternate]` (or no `rel`) |
| artwork | `itunes:image@href`, `media:thumbnail@url` | `media:thumbnail@url` |

**Playable media**: MIME `audio/*` (mp3, mp4/m4a, aac, ogg/opus where the platform plays it),
`video/mp4`, `video/quicktime`, `application/x-mpegURL` / `application/vnd.apple.mpegurl` (HLS);
when the MIME is missing or `application/octet-stream`, the address's extension decides
(`.mp3 .m4a .aac .mp4 .m4v .mov .m3u8 .ogg .opus`). Anything else is `other` (not playable; FR edge
case "Episode with no playable file").

## Order

Items keep document order as `feed_order`. Display order is by date, newest first, with undated
items after dated ones in feed order (data-model.md).

## Not supported in this feature

Paged feeds (RFC 5005 `rel=next`), Podcasting 2.0 chapters, transcripts, alternate enclosures and
funding tags (read and ignored), JSON Feed. Each can be added without a schema change (fields go in
new nullable columns or are derived at read time).
