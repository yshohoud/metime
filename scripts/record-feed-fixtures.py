#!/usr/bin/env python3
"""Records the feed fixtures for feature 005 (tasks.md T003, SC-002).

Downloads each public feed in FEEDS once, trims it to its first MAX_ITEMS items (keeping the
document's own bytes, encoding and namespaces) and writes it to
shared/src/commonTest/resources/feeds/real/<name>.xml. Feeds that fail are listed, not retried.
Tests never fetch feeds (Constitution IX); run this by hand to refresh the set, then regenerate the
golden files with `./gradlew :shared:jvmTest -Pmetime.recordGoldens=true`.

Usage: python3 scripts/record-feed-fixtures.py [name ...]
"""
import re
import sys
import urllib.request
from pathlib import Path

MAX_ITEMS = 20
OUT = Path(__file__).resolve().parent.parent / "shared/src/commonTest/resources/feeds/real"
AGENT = "MeTime/fixtures"

# name, address, what it covers
FEEDS = [
    ("npr-planet-money", "https://feeds.npr.org/510289/podcast.xml", "podcast, NPR, RSS 2.0 + itunes"),
    ("nyt-the-daily", "https://feeds.simplecast.com/54nAGcIl", "podcast, Simplecast"),
    ("twit", "https://feeds.twit.tv/twit.xml", "podcast, audio"),
    ("twit-video", "https://feeds.twit.tv/twit_video_hd.xml", "video podcast (video/mp4)"),
    ("atp", "https://atp.fm/episodes?format=rss", "podcast, Squarespace-style"),
    ("the-talk-show", "https://daringfireball.net/thetalkshow/rss", "podcast, hand-made feed"),
    ("relay-connected", "https://www.relay.fm/connected/feed", "podcast, Relay"),
    ("99pi", "https://feeds.simplecast.com/BqbsxVfO", "podcast, large archive"),
    ("this-american-life", "https://www.thisamericanlife.org/podcast/rss.xml", "podcast"),
    ("vergecast", "https://feeds.megaphone.fm/vergecast", "podcast, Megaphone"),
    ("lex-fridman", "https://lexfridman.com/feed/podcast/", "podcast, WordPress plugin"),
    ("changelog", "https://changelog.com/podcast/feed", "podcast, chapters (ignored)"),
    ("talk-python", "https://talkpython.fm/episodes/rss", "podcast"),
    ("python-bytes", "https://pythonbytes.fm/episodes/rss", "podcast"),
    ("bbc-global-news", "https://podcasts.files.bbci.co.uk/p02nq0gn.rss", "podcast, BBC"),
    ("hard-fork", "https://feeds.simplecast.com/l2i9YnTd", "podcast"),
    ("syntax", "https://feed.syntax.fm/rss", "podcast"),
    ("darknet-diaries", "https://feeds.megaphone.fm/darknetdiaries", "podcast, Megaphone"),
    ("radiolab", "https://feeds.simplecast.com/EmVW7VGp", "podcast"),
    ("freakonomics", "https://feeds.simplecast.com/Y8lFbOT4", "podcast"),
    ("fireside-sample", "https://feeds.fireside.fm/bibleinayear/rss", "podcast, Fireside"),
    ("buzzsprout-sample", "https://feeds.buzzsprout.com/1.rss", "podcast, Buzzsprout"),
    ("libsyn-sample", "https://dancarlinhh.libsyn.com/rss", "podcast, Libsyn, long episodes"),
    ("acast-sample", "https://feeds.acast.com/public/shows/the-rest-is-history-podcast", "podcast, Acast"),
    ("daring-fireball", "https://daringfireball.net/feeds/main", "blog, Atom"),
    ("xkcd-atom", "https://xkcd.com/atom.xml", "blog, Atom, summaries"),
    ("xkcd-rss", "https://xkcd.com/rss.xml", "blog, RSS, summaries"),
    ("rust-blog", "https://blog.rust-lang.org/feed.xml", "blog, Atom, full content"),
    ("go-blog", "https://go.dev/blog/feed.atom", "blog, Atom"),
    ("simon-willison", "https://simonwillison.net/atom/everything/", "blog, Atom"),
    ("jvns", "https://jvns.ca/atom.xml", "blog, Atom, full content"),
    ("overreacted", "https://overreacted.io/rss.xml", "blog, RSS"),
    ("github-blog", "https://github.blog/feed/", "blog, WordPress, content:encoded"),
    ("wordpress-news", "https://wordpress.org/news/feed/", "blog, WordPress"),
    ("techcrunch", "https://techcrunch.com/feed/", "blog, WordPress, summaries"),
    ("the-verge", "https://www.theverge.com/rss/index.xml", "blog, Atom"),
    ("ars-technica", "https://feeds.arstechnica.com/arstechnica/index", "blog, RSS"),
    ("hnrss", "https://hnrss.org/frontpage", "blog, links only"),
    ("ghost-blog", "https://ghost.org/blog/rss/", "blog, Ghost"),
    ("substack-acx", "https://www.astralcodexten.com/feed", "blog, Substack"),
    ("substack-noahpinion", "https://www.noahpinion.blog/feed", "blog, Substack"),
    ("medium-netflix", "https://medium.com/feed/netflix-techblog", "blog, Medium"),
    ("blogger-android", "https://android-developers.googleblog.com/feeds/posts/default", "blog, Blogger Atom"),
    ("blogger-google", "https://googleblog.blogspot.com/feeds/posts/default?alt=rss", "blog, Blogger RSS"),
    ("nyt-home", "https://rss.nytimes.com/services/xml/rss/nyt/HomePage.xml", "news, RSS, media:content images"),
    ("bbc-news", "https://feeds.bbci.co.uk/news/rss.xml", "news, RSS"),
    ("slashdot-rdf", "https://rss.slashdot.org/Slashdot/slashdotMain", "RSS 1.0 (RDF)"),
    ("kernel-org", "https://www.kernel.org/feeds/kdist.xml", "RSS, no dates in some items"),
    ("python-insider", "https://pythoninsider.blogspot.com/feeds/posts/default", "blog, Blogger Atom"),
    ("stratechery", "https://stratechery.com/feed/", "blog, WordPress, summaries only"),
    ("nasa-image", "https://www.nasa.gov/feed/", "blog, WordPress"),
]


def trim(data: bytes) -> bytes:
    """Keeps the document up to and including its first MAX_ITEMS items or entries."""
    for tag in (b"item", b"entry"):
        ends = [m.end() for m in re.finditer(rb"</(?:[A-Za-z0-9]+:)?" + tag + rb"\s*>", data)]
        if not ends:
            continue
        if len(ends) <= MAX_ITEMS:
            return data
        cut = ends[MAX_ITEMS - 1]
        closing = b"</channel>\n</rss>\n" if tag == b"item" else b"</feed>\n"
        if re.search(rb"<rdf:RDF", data[:2000]):
            closing = b"</rdf:RDF>\n"
        elif tag == b"item" and not re.search(rb"<channel[ >]", data[:5000]):
            closing = b"</rss>\n"
        return data[:cut] + b"\n" + closing
    return data


def main(names: list[str]) -> int:
    OUT.mkdir(parents=True, exist_ok=True)
    failed = []
    for name, url, _ in FEEDS:
        if names and name not in names:
            continue
        try:
            request = urllib.request.Request(url, headers={"User-Agent": AGENT, "Accept": "application/rss+xml, application/atom+xml, application/xml;q=0.9, */*;q=0.5"})
            with urllib.request.urlopen(request, timeout=30) as response:
                data = response.read(25 * 1024 * 1024)
            if b"<rss" not in data[:4000] and b"<feed" not in data[:4000] and b"<rdf:RDF" not in data[:4000]:
                raise ValueError("not a feed")
            (OUT / f"{name}.xml").write_bytes(trim(data))
            print(f"ok   {name}")
        except Exception as error:  # noqa: BLE001 - a recording script: report and go on.
            failed.append(name)
            print(f"FAIL {name}: {type(error).__name__} {error}")
    readme = ["# Recorded feeds (feature 005, SC-002)", "",
              f"Public feeds recorded by `scripts/record-feed-fixtures.py`, trimmed to {MAX_ITEMS} items.", "",
              "| File | Source | Covers |", "|------|--------|--------|"]
    for name, url, covers in FEEDS:
        if (OUT / f"{name}.xml").exists():
            readme.append(f"| `{name}.xml` | {url} | {covers} |")
    (OUT / "README.md").write_text("\n".join(readme) + "\n")
    print(f"{len(FEEDS) - len(failed)} recorded, {len(failed)} failed")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
