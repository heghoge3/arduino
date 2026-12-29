#!/usr/bin/env bash
# Host-only. Exercise the camp queue and cold recovery against storage.cpp.
set -euo pipefail
cd "$(dirname "$0")/../.."
d="$(mktemp -d)"
trap 'rm -f "$d/recover.inc" "$d/restore.inc" "$d/flush.inc" "$d/ensure.inc" "$d/queue.inc" "$d/correction.inc" "$d/storage_test"; rmdir "$d"' EXIT
sed -n '/^void recoverColdBoot() {/,/^}/p' src/main.cpp > "$d/recover.inc"
sed -n '/^bool restoreSavedTrack(bool retry) {/,/^}/p' src/main.cpp > "$d/restore.inc"
test -s "$d/recover.inc"
test -s "$d/restore.inc"
sed -n '/^void flushCamp() {/,/^}/p' src/main.cpp > "$d/flush.inc"
test -s "$d/flush.inc"
sed -n '/^void ensureStorage() {/,/^}/p' src/main.cpp > "$d/ensure.inc"
test -s "$d/ensure.inc"
sed -n '/^  if (camp) {$/,/^  } else {$/p' src/main.cpp | sed -e '1d;$d' > "$d/queue.inc"
test -s "$d/queue.inc"
sed -n '/^  if (H.phase != hike::ENDED .*g_shiftFromPoint != NO_SHIFT) {$/,/^  }$/p' src/main.cpp | sed -e '1d;$d' > "$d/correction.inc"
test -s "$d/correction.inc"
for case in test_host/storage/*_test.cpp; do
  core=()
  if [[ "$case" == */recovery_test.cpp ]]; then core=(lib/core/{walk_distance,altitude_filter,spoof}.cpp); fi
  "${CXX:-g++}" -std=gnu++17 -Wall -Wextra -Wno-format -Wno-sign-compare \
    -Itest_host/storage -Itest_host -Iinclude -Isrc -Ilib/core -I"$d" \
    -O1 -ffunction-sections -fdata-sections -Wl,--gc-sections \
    "$case" src/storage.cpp lib/core/{proto,hike_files,blacklist_defaults}.cpp "${core[@]}" \
    -o "$d/storage_test" "$@"
  "$d/storage_test"
done
