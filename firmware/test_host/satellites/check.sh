#!/usr/bin/env bash
# Real NMEA parser, SATS encoder, radio task and sendSats call with a mock BLE peer.
set -euo pipefail
cd "$(dirname "$0")/../.."
d="$(mktemp -d)"
trap 'rm -f "$d/radio.inc" "$d/send.inc" "$d/test"; rmdir "$d"' EXIT
sed -n '/^namespace radio {/,$p' src/radio.cpp > "$d/radio.inc"
sed -n '/^void sendSats() {/,/^}/p' src/main.cpp > "$d/send.inc"
test -s "$d/radio.inc" && test -s "$d/send.inc"
for test in test_host/satellites/*.cpp; do
  "${CXX:-g++}" -std=gnu++17 -Wall -Wextra -Werror -Wno-unused-parameter -O1 -DV2_SLIDER_BENCH=1 \
    -Iinclude -Isrc -Ilib/core -Itest_host/radio -I"$d" "$test" lib/core/{nmea,proto}.cpp \
    -o "$d/test" "$@"
  "$d/test"
done
