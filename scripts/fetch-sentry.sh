#!/bin/sh
# Downloads the official Sentry Cocoa static xcframework into iosApp/Vendor (not committed),
# verifying Sentry's published SHA-256 (T078). Run by the iOS build and CI; does nothing when the
# right version is already there.
#
# Why not Swift Package Manager: SPM's binary-target download stalled indefinitely on our machines,
# and this keeps the same artifact with the same checksum check.
set -eu

VERSION="9.36.0"
SHA256="a449c2594ae1cd89a607e126029543237dc074621c305ae82a4d0f53567c4628"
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
