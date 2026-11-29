#!/bin/sh
# T105: fails if the iOS release build contains debug-only code or test fixtures.
# Usage: scripts/check-release-ios.sh path/to/MeTime.app
set -eu
APP="$1"
fail=0
if [ -e "$APP/sample-library-10k.db" ]; then
  echo "release app contains the 10,000-item sample library"; fail=1
fi
for marker in "metime-simulate-startup" "metime-clock-offset-hours" "metime-record-network" \
              "NetworkRecorder" "DebugMenu" "SimulatedFailureDriverFactory" "Debug menu"; do
  if LC_ALL=C grep -a -q "$marker" "$APP/MeTime"; then
    echo "release app contains debug-only code: \"$marker\""; fail=1
  fi
done
exit $fail
