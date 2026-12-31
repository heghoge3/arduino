#!/usr/bin/env bash
# Exercise the exact startup code with synthetic reset and NVS results.
set -euo pipefail
cd "$(dirname "$0")/../.."
d="$(mktemp -d)"
trap 'rm -f "$d/boot.inc" "$d/boot"; rmdir "$d"' EXIT
sed -n '/^void logBoot() {/,/^}/p' src/main.cpp > "$d/boot.inc"
test -s "$d/boot.inc"
"${CXX:-g++}" -std=gnu++17 -O1 -Wall -Wextra -Werror -Iinclude -Isrc -Ilib/core \
    -I"$d" test_host/boot/scenario.cpp -o "$d/boot" "$@"
"$d/boot"
