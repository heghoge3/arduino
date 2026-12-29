#!/usr/bin/env bash
# Host-only. Exercise the exact camp queue draining loop against storage.cpp.
set -euo pipefail
cd "$(dirname "$0")/../.."
d="$(mktemp -d)"
trap 'rm -f "$d/flush.inc" "$d/storage_test"; rmdir "$d"' EXIT
sed -n '/^void flushCamp() {/,/^}/p' src/main.cpp > "$d/flush.inc"
test -s "$d/flush.inc"
for case in test_host/storage/*_test.cpp; do
  "${CXX:-g++}" -std=gnu++17 -Wall -Wextra -Wno-format -Wno-sign-compare \
    -Itest_host/storage -Itest_host -Iinclude -Isrc -Ilib/core -I"$d" \
    -O1 -ffunction-sections -fdata-sections -Wl,--gc-sections \
    "$case" src/storage.cpp lib/core/{proto,hike_files,blacklist_defaults}.cpp \
    -o "$d/storage_test" "$@"
  "$d/storage_test"
done
