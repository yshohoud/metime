
## Hand-made cases (`cases/`)

| File | Covers |
|------|--------|
| `rss-podcast.xml` | Every RSS 2.0 show and item field; key fallbacks (guid → enclosure → link → hash); `media:content` choice; octet-stream by extension; a non-playable PDF; sloppy dates; durations in seconds, mm:ss and h:mm:ss; content sanitising |
| `atom-blog.xml` | Atom text constructs (`text`, `html`, `xhtml`); `published` over `updated`; relative links and logo; a bare date; a video enclosure |
| `sloppy.xml` | HTML named entities, a bare `&`, an unknown entity; a capitalised iTunes namespace; unreadable dates and durations |
| `truncated.xml` | XML cut off after three complete items |
| `page-with-feeds.html` | An HTML page announcing an RSS and an Atom feed (one twice) |
| `not-a-feed.json` | Something that isn't a feed |

## Hostile cases (`hostile/`, Constitution X)

| File | Covers |
|------|--------|
| `xxe.xml` | A DTD declaring external entities (a file and a URL) |
| `billion-laughs.xml` | Nested entity expansion |
| `script-content.xml` | `javascript:` links, scripts, styles, event handlers, SVG, forms, objects, iframes and video in content |

Generated in the tests rather than committed: a 50 MB text node, deep nesting, and a 1,500-item
podcast (`FeedParserSecurityTest`).

## Golden files

`real/*.expected.json` is what `FeedParser` makes of each recorded feed; `FeedGoldenTest`
compares them on JVM and iOS. Re-record after a deliberate change:
`RECORD_FEED_GOLDENS=1 ./gradlew :shared:jvmTest --tests '*RecordFeedGoldens*'`.
