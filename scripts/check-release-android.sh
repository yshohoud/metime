#!/bin/sh
# T105: fails if the Android release build contains debug-only code or test fixtures.
# Usage: scripts/check-release-android.sh path/to/app-release.apk
set -eu
APK="$1"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
unzip -o -q "$APK" -d "$WORK"
ls "$WORK"/classes*.dex >/dev/null 2>&1 || { echo "no dex files in $APK"; exit 2; }

fail=0
if find "$WORK" -name "sample-library-10k.db" | grep -q .; then
  echo "release APK contains the 10,000-item sample library"; fail=1
fi
# Feature 002: the sample pictures and any cleartext network config are debug-only.
if find "$WORK" -path "*sample-pictures*" | grep -q .; then
  echo "release APK contains the sample pictures"; fail=1
fi
# The release manifest must not allow cleartext or point at a network security config.
AAPT2="$(ls -d "${ANDROID_HOME:-$HOME/Library/Android/sdk}"/build-tools/*/aapt2 2>/dev/null | sort -V | tail -1)"
[ -x "$AAPT2" ] || { echo "aapt2 not found: set ANDROID_HOME"; exit 2; }
if "$AAPT2" dump xmltree --file AndroidManifest.xml "$APK" | grep -E -q "networkSecurityConfig|usesCleartextTraffic\(.*\)=true"; then
  echo "release manifest allows cleartext or sets a network security config (debug-only)"; fail=1
fi
# R8 renames classes, so look for strings that only debug code contains. "coverartarchive.org":
# album covers online stay out of release builds until MetaBrainz confirms a paid app may use the
# Cover Art Archive (constitution 2.6.0, BuildVariantHooks.MUSIC_COVERS_ONLINE_ALLOWED); R8 drops
# the lookup, and the address with it, when nothing in the release calls it.
for marker in "metime-debug" "simulated_startup" "clock_offset_hours" "simulate_migration_failure" \
              "Debug menu" "SimulatedFailure" "FailingMigrationSchema" "metime-sample" "sample-pictures/" \
              "simulate_feed_error" "Simulated read failure" \
              "coverartarchive.org"; do
  if cat "$WORK"/classes*.dex | LC_ALL=C grep -a -q "$marker"; then
    echo "release APK contains debug-only code: \"$marker\""; fail=1
  fi
done
exit $fail
