#!/usr/bin/env bash
# Host-only: exercise wake classification and LCD supply decisions from setup().
set -euo pipefail
cd "$(dirname "$0")/../.."
d="$(mktemp -d)"
trap 'rm -f "$d/display.inc" "$d/count.inc" "$d/button.inc" "$d/test"; rmdir "$d"' EXIT
sed -n '/^  \/\/ Start the LCD rail early/,/^  if (displayWake /p' src/main.cpp > "$d/display.inc"
sed -n '/^    dlog::Counters& c = dlog::counters();/,/^  }$/p' src/main.cpp | sed '$d' > "$d/count.inc"
sed -n '/^  gps::begin();/,/^  ui::begin(cold,/p' src/main.cpp > "$d/button.inc"
for part in display count button; do test -s "$d/$part.inc"; done
"${CXX:-g++}" -std=gnu++17 -Wall -Wextra -Werror -I"$d" \
  test_host/wake/wake_test.cpp -o "$d/test" "$@"
"$d/test"
