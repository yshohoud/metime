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
if find "$WORK/res" -name "network_security_config*" 2>/dev/null | grep -q .; then
  echo "release APK contains a network security config (cleartext is debug-only)"; fail=1
fi
# R8 renames classes, so look for strings that only debug code contains.
for marker in "metime-debug" "simulated_startup" "clock_offset_hours" "simulate_migration_failure" \
              "Debug menu" "SimulatedFailure" "FailingMigrationSchema" "metime-sample" "sample-pictures/"; do
  if cat "$WORK"/classes*.dex | LC_ALL=C grep -a -q "$marker"; then
    echo "release APK contains debug-only code: \"$marker\""; fail=1
  fi
done
exit $fail
