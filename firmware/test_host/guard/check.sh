#!/bin/bash
# Compile the production NVS adapter, button loop and sleep logic with a fake clock.
set -euo pipefail
cd "$(dirname "$0")/../.."
d="$(mktemp -d)"
trap 'rm -f "$d/guard.inc" "$d/runtime.inc" "$d/guard"; rmdir "$d"' EXIT
sed '/^#include </d' src/guard_boot.cpp > "$d/guard.inc"
sed -n '/^void flushLog() {/,/^}/p; /^void publishReadings() {/,/^}/p' src/main.cpp > "$d/runtime.inc"
sed -n '/^void flushCamp() {/,/^}/p' src/main.cpp >> "$d/runtime.inc"
echo 'void reserve() {' >> "$d/runtime.inc"
sed -n '/guardedboot::mark(startguard::Phase::Reserve);/,/guardedboot::mark(startguard::Phase::Clear);/p' src/main.cpp >> "$d/runtime.inc"
echo '}' >> "$d/runtime.inc"
echo 'void recovery() {' >> "$d/runtime.inc"
sed -n '/guardedboot::mark(startguard::Phase::Recover);/,/guardedboot::mark(startguard::Phase::Clear);/p' src/main.cpp >> "$d/runtime.inc"
echo '}' >> "$d/runtime.inc"
echo 'void window() {' >> "$d/runtime.inc"
sed -n '/guardedboot::mark(startguard::Phase::Window);/,/guardedboot::mark(startguard::Phase::Clear);/p' src/main.cpp >> "$d/runtime.inc"
echo '}' >> "$d/runtime.inc"
"${CXX:-g++}" -std=gnu++17 -DV2_START_GUARD=1 -O1 -Wall -Wextra -Werror \
    -Iinclude -Isrc -Ilib/core -I"$d" test_host/guard/scenario.cpp -o "$d/guard" "$@"
"$d/guard"
