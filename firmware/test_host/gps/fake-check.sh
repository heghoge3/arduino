#!/usr/bin/env bash
# Run in a new process per anchor: the real one-shot phone anchor must stay one-shot.
set -euo pipefail
cd "$(dirname "$0")/../.."
d="$(mktemp -d)"
trap 'rm -f "$d/feed"; rmdir "$d"' EXIT
g++ -DFAKE_SENSORS -std=gnu++17 -Wall -Wextra -Wno-sign-compare \
  -Itest_host/gps -Itest_host -Iinclude -Isrc -Ilib/core \
  test_host/gps/fake.cpp src/gps.cpp lib/core/nmea.cpp -o "$d/feed" "$@"
status=0
while read -r lat lon; do
  "$d/feed" "$lat" "$lon" || status=1
done <<'LOCATIONS'
60.158 30.515
-33.8 151.2
43.5 -79.3
-16.5 -68.1
0 179.999998
0 -179.999998
89.999995 15
-90 -63
90 10
0.99999175 18
0 -0.000002
LOCATIONS
exit "$status"
