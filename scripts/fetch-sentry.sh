#!/bin/sh
# Downloads the official Sentry Cocoa static xcframework into iosApp/Vendor (not committed),
# verifying Sentry's published SHA-256 (T078). Run by the iOS build and CI; does nothing when the
# right version is already there.
#
# Why not Swift Package Manager: SPM's binary-target download stalled indefinitely on our machines,
# and this keeps the same artifact with the same checksum check.
set -eu

VERSION="9.34.0"
SHA256="1ee80dfb1bd94295f419a7a026467ce35a68143fb8da9f5e672264546b8f7c0d"
URL="https://github.com/getsentry/sentry-cocoa/releases/download/$VERSION/Sentry.xcframework.zip"

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
VENDOR="$ROOT/iosApp/Vendor"
STAMP="$VENDOR/.sentry-$VERSION"

if [ -f "$STAMP" ] && [ -d "$VENDOR/Sentry.xcframework" ]; then
  exit 0
fi

mkdir -p "$VENDOR"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
curl --fail --silent --show-error --location --retry 3 -o "$TMP/sentry.zip" "$URL"
echo "$SHA256  $TMP/sentry.zip" | shasum -a 256 -c - >/dev/null
rm -rf "$VENDOR/Sentry.xcframework" "$VENDOR"/.sentry-*
unzip -q "$TMP/sentry.zip" -d "$TMP/unzipped"
mv "$TMP/unzipped/Sentry.xcframework" "$VENDOR/Sentry.xcframework"
curl --fail --silent --show-error --location -o "$VENDOR/Sentry-LICENSE.md" \
  "https://raw.githubusercontent.com/getsentry/sentry-cocoa/$VERSION/LICENSE.md"
touch "$STAMP"
echo "Sentry $VERSION ready in iosApp/Vendor"
