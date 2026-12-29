#!/usr/bin/env bash
# Real firmware paths, a typed in-memory Preferences store and no hardware.
set -euo pipefail
cd "$(dirname "$0")/../.."
d="$(mktemp -d)"
trap 'rm -f "$d/test" "$d"/*.inc; rmdir "$d"' EXIT
sed -n '/^void loadSettings() {/,/^}/p' src/main.cpp > "$d/load.inc"
test -s "$d/load.inc"
for case in test_host/settings/*_test.cpp; do
  "${CXX:-g++}" -std=gnu++17 -Wall -Wextra -Werror -Itest_host/settings -Iinclude -Isrc -Ilib/core \
    -I"$d" -O1 "$case" lib/core/{logic,proto,hike_navigation,spoof}.cpp -o "$d/test" "$@"
  "$d/test"
done
