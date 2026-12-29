#!/usr/bin/env bash
# Real diagnostic log implementation, fake clocks and byte store.
set -euo pipefail
cd "$(dirname "$0")/../.."
d="$(mktemp -d)"
trap 'rm -f "$d/test" "$d/rotation.inc" "$d/pump.inc" "$d/start.inc"; rmdir "$d"' EXIT
sed -n '/^void discardStaleTransfers() {/,/^}/p; /^void serviceLogRotation() {/,/^}/p' src/main.cpp > "$d/rotation.inc"
test -s "$d/rotation.inc"
sed -n '/^int syncSlot(/p; /^void startSync(/,/^}/p' src/main.cpp > "$d/start.inc"
test -s "$d/start.inc"
sed -n '/^void pumpSync() {/,/^}/p' src/main.cpp > "$d/pump.inc"
test -s "$d/pump.inc"
for case in test_host/journal/*_test.cpp; do
  "${CXX:-g++}" -std=gnu++17 -Wall -Wextra -Wno-format -Wno-sign-compare \
    -Itest_host/journal -I"$d" -Isrc -Iinclude -Ilib/core -O1 "$case" src/dlog.cpp \
    lib/core/{logbuf,proto}.cpp -o "$d/test" "$@"
  "$d/test"
done
