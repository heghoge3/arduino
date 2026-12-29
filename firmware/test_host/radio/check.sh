#!/usr/bin/env bash
# Compile the actual radio task and its callers against local stubs.
set -euo pipefail
cd "$(dirname "$0")/../.."
d="$(mktemp -d)"
trap 'rm -f "$d/radio.inc" "$d/alerts.inc" "$d/test"; rmdir "$d"' EXIT
sed -n '/^namespace radio {/,$p' src/radio.cpp > "$d/radio.inc"
sed -n '/^void updateAlerts(uint8_t active) {/,/^}/p' src/main.cpp > "$d/alerts.inc"
test -s "$d/radio.inc" && test -s "$d/alerts.inc"
for test in test_host/radio/*.cpp; do
"${CXX:-g++}" -std=gnu++17 -Wall -Wextra -Werror -Wno-unused-parameter -O1 -DV2_SLIDER_BENCH=1 \
  -Iinclude -Isrc -Ilib/core -I"$d" "$test" lib/core/{logic,proto}.cpp \
  -o "$d/test" "$@"
"$d/test"
done
