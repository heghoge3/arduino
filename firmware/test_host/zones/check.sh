#!/usr/bin/env bash
# Exercise the real BLE handlers and JSON I/O against simulated NVS and SD.
set -euo pipefail
cd "$(dirname "$0")/../.."
d="$(mktemp -d)"
trap 'rm -f "$d/zones" "$d/"*.inc; rmdir "$d"' EXIT
sed -n '
  /^bool readZoneVersion(/,/^}/p
  /^void loadBlacklist() {/,/^}/p
' src/main.cpp > "$d/load.inc"
sed -n '/^    case proto::CMD_BLACKLIST_V2:$/,/^    }$/p' src/main.cpp > "$d/set.inc"
test -s "$d/load.inc"
test -s "$d/set.inc"
"${CXX:-g++}" -std=gnu++17 -Wall -Wextra -Wno-format -Wno-sign-compare \
  -Itest_host/storage -Itest_host/settings -Itest_host -Iinclude -Isrc -Ilib/core -I"$d" \
  -O1 -ffunction-sections -fdata-sections -Wl,--gc-sections \
  test_host/zones/zones.cpp src/storage.cpp lib/core/{proto,hike_files,blacklist_defaults,spoof}.cpp \
  -o "$d/zones" "$@"
"$d/zones"
