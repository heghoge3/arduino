#!/usr/bin/env bash
# Capture the real warning transitions, heartbeat, USB "st" and mode log.
set -euo pipefail
cd "$(dirname "$0")/../.."
d="$(mktemp -d)"
trap 'rm -f "$d/watch.inc" "$d/status.inc" "$d/mode.inc" "$d/test"; rmdir "$d"' EXIT
sed -n '/^struct Watch {/,/^void watchState() {/p; /^void watchState() {/,/^}$/ { /^void watchState() {/!p; }' src/main.cpp > "$d/watch.inc"
sed -n '/^    } else if (!strcmp(line, "st")) {/,/^      Serial.printf("GPS /p' src/main.cpp | sed '1d;$d' > "$d/status.inc"
sed -n '/^    static const char\* names\[\] = {"стоянка"/,/^    if (before == logic::CAMP) flushCamp();$/p' src/main.cpp | sed '$d' > "$d/mode.inc"
grep -q 'watchState()' "$d/watch.inc"
grep -q 'Serial.printf' "$d/status.inc"
grep -q 'M_PWR' "$d/mode.inc"
"${CXX:-g++}" -std=gnu++17 -Wall -Werror -Ilib/core -Isrc -Iinclude -I"$d" \
   -O1 test_host/power_log/trace.cpp lib/core/logic.cpp -o "$d/test" "$@"
"$d/test"
