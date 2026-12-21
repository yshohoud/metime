#!/usr/bin/env bash
# Feature 007 (research R12): generates the small tagged audio files the music tests use. Never the
# owner's music. Needs ffmpeg. The output is committed; run again only after changing this script.
#
# Layout (folder and file names deliberately disagree with the tags: names come only from tags, FR-010):
#   Wrong Folder Name/        "Quiet Hours" by The Fixtures, MP3 tracks 1-3, embedded cover, 1987, genre "(17)"
#   Disc 1/, Disc 2/          "Two Sides" by Split Band, M4A, disc 1 tracks 1-2 and disc 2 track 1, 2005-01-25
#   Mix/                      "Mixed Bag", two MP3s by different artists and no album artist (Various artists)
#   Loose/                    an untagged MP3, a folder picture cover.jpg and a WMA file
#   Private/                  "Kept Private", an M4A and an MP3 carrying PRIVATE-MARKER in tags MeTime never reads
set -euo pipefail

cd "$(dirname "$0")/.."
out="$(mktemp -d)"
trap 'rm -rf "$out"' EXIT
ff=(ffmpeg -hide_banner -loglevel error -y)
bitexact=(-fflags +bitexact -flags:a +bitexact)

"${ff[@]}" -f lavfi -i "color=c=0xC4621B:s=64x64" -frames:v 1 "$out/cover.png"
"${ff[@]}" -f lavfi -i "color=c=0x1B62C4:s=64x64" -frames:v 1 "$out/folder-cover.jpg"

silence=(-f lavfi -t 3 -i "anullsrc=r=44100:cl=mono")

mp3() { # dir file [ -metadata k=v ... ]
  local dir="$1" name="$2"; shift 2
  mkdir -p "$out/music/$dir"
  "${ff[@]}" "${silence[@]}" -c:a libmp3lame -b:a 32k -id3v2_version 3 "${bitexact[@]}" "$@" \
    "$out/music/$dir/$name"
}

mp3_cover() { # dir file [ -metadata k=v ... ]
  local dir="$1" name="$2"; shift 2
  mkdir -p "$out/music/$dir"
  "${ff[@]}" "${silence[@]}" -i "$out/cover.png" -map 0:a -map 1:v -c:a libmp3lame -b:a 32k -c:v png \
    -id3v2_version 3 -metadata:s:v title="Album cover" -metadata:s:v comment="Cover (front)" \
    "${bitexact[@]}" "$@" "$out/music/$dir/$name"
}

m4a_cover() { # dir file [ -metadata k=v ... ]
  local dir="$1" name="$2"; shift 2
  mkdir -p "$out/music/$dir"
  "${ff[@]}" "${silence[@]}" -i "$out/cover.png" -map 0:a -map 1:v -c:a aac -b:a 32k -c:v png \
    -disposition:v attached_pic "${bitexact[@]}" "$@" "$out/music/$dir/$name"
}

quiet=(-metadata album="Quiet Hours" -metadata album_artist="The Fixtures" -metadata artist="The Fixtures"
  -metadata date=1987)
mp3_cover "Wrong Folder Name" "c.mp3" "${quiet[@]}" -metadata title="First Light" -metadata track=1/3 -metadata genre="(17)"
mp3_cover "Wrong Folder Name" "a.mp3" "${quiet[@]}" -metadata title="Second Wind" -metadata track=2/3 -metadata genre="(17)"
mp3_cover "Wrong Folder Name" "b.mp3" "${quiet[@]}" -metadata title="Third Time" -metadata track=3/3 -metadata genre=Rock

sides=(-metadata album="Two Sides" -metadata album_artist="Split Band" -metadata artist="Split Band"
  -metadata date=2005-01-25T00:00:00Z -metadata genre=Pop)
m4a_cover "Disc 2" "01.m4a" "${sides[@]}" -metadata title="Side B Opener" -metadata track=1/1 -metadata disc=2/2
m4a_cover "Disc 1" "02.m4a" "${sides[@]}" -metadata title="Side A Closer" -metadata track=2/2 -metadata disc=1/2
m4a_cover "Disc 1" "01.m4a" "${sides[@]}" -metadata title="Side A Opener" -metadata track=1/2 -metadata disc=1/2

mp3 "Mix" "one.mp3" -metadata album="Mixed Bag" -metadata artist="Singer One" -metadata title="Song One" -metadata track=1
mp3 "Mix" "two.mp3" -metadata album="Mixed Bag" -metadata artist="Singer Two" -metadata title="Song Two" -metadata track=2

mp3 "Loose" "untagged.mp3" -map_metadata -1
cp "$out/folder-cover.jpg" "$out/music/Loose/cover.jpg"
"${ff[@]}" "${silence[@]}" -c:a wmav2 -b:a 32k "${bitexact[@]}" -metadata title="Not Playable" \
  -metadata album="Quiet Hours" -metadata album_artist="The Fixtures" "$out/music/Loose/old.wma"

# Tags outside MeTime's allow-list (research R6): a freeform MP4 key and an ID3 TXXX frame.
mkdir -p "$out/music/Private"
"${ff[@]}" "${silence[@]}" -c:a aac -b:a 32k -movflags use_metadata_tags "${bitexact[@]}" \
  -metadata album="Kept Private" -metadata artist="Quiet Person" -metadata title="Private One" -metadata track=1 \
  -metadata purchase_account=PRIVATE-MARKER "$out/music/Private/p1.m4a"
mp3 "Private" "p2.mp3" -metadata album="Kept Private" -metadata artist="Quiet Person" -metadata title="Private Two" \
  -metadata track=2 -metadata private_note=PRIVATE-MARKER

for dest in androidApp/src/androidTest/assets/music iosApp/MeTimeUITests/Music; do
  rm -rf "$dest"
  mkdir -p "$(dirname "$dest")"
  cp -R "$out/music" "$dest"
done
echo "Music fixtures written."
