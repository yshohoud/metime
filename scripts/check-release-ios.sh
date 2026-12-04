#!/bin/sh
# T105: fails if the iOS release build contains debug-only code or test fixtures.
# Usage: scripts/check-release-ios.sh path/to/MeTime.app
set -eu
APP="$1"
[ -f "$APP/MeTime" ] || { echo "no app binary at $APP/MeTime"; exit 2; }
fail=0
if [ -e "$APP/sample-library-10k.db" ]; then
  echo "release app contains the 10,000-item sample library"; fail=1
fi
# Feature 002: the sample pictures and any App Transport Security exception are debug-only.
if [ -e "$APP/sample-pictures" ]; then
  echo "release app contains the sample pictures"; fail=1
fi
for plist in "$APP/Info.plist" "$APP"/PlugIns/*.appex/Info.plist; do
  [ -f "$plist" ] || continue
  if plutil -convert xml1 -o - "$plist" | grep -q "NSAppTransportSecurity"; then
    echo "release build has an App Transport Security exception: ${plist#"$APP"/}"; fail=1
  fi
done
for marker in "metime-simulate-startup" "metime-clock-offset-hours" "metime-record-network" \
              "NetworkRecorder" "DebugMenu" "SimulatedFailureDriverFactory" "Simulated startup failure" "Debug menu" \
              "SamplePictureLoader" "metime-picture-test-library" "metime-test-markers" \
              "metime-simulate-feed-error" "metime-sample" "DebugTestPictures" "metime-undo-seconds" "LocalTestAddresses"; do
  for binary in "$APP/MeTime" "$APP"/PlugIns/*.appex/MeTimeShare; do
    [ -f "$binary" ] || continue
    if LC_ALL=C grep -a -q "$marker" "$binary"; then
      echo "release build contains debug-only code: \"$marker\" in ${binary#"$APP"/}"; fail=1
    fi
  done
done
# Every required-reason API category Sentry declares must be in the app's manifest (T155).
SENTRY_MANIFEST="$(dirname "$0")/../iosApp/Vendor/Sentry.xcframework/ios-arm64_x86_64-simulator/Sentry.framework/PrivacyInfo.xcprivacy"
if [ -f "$SENTRY_MANIFEST" ]; then
  for category in $(plutil -convert xml1 -o - "$SENTRY_MANIFEST" | grep -o 'NSPrivacyAccessedAPICategory[A-Za-z]*' | sort -u); do
    if ! plutil -convert xml1 -o - "$APP/PrivacyInfo.xcprivacy" | grep -q "$category"; then
      echo "the app's privacy manifest doesn't declare $category, which Sentry uses"; fail=1
    fi
  done
fi
exit $fail
