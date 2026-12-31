#!/bin/bash
# Compile the production NVS adapter, button loop and sleep logic with a fake clock.
set -euo pipefail
cd "$(dirname "$0")/../.."
d="$(mktemp -d)"
trap 'rm -f "$d/guard.inc" "$d/guard"; rmdir "$d"' EXIT
sed '/^#include </d' src/guard_boot.cpp > "$d/guard.inc"
"${CXX:-g++}" -std=gnu++17 -DV2_START_GUARD=1 -O1 -Wall -Wextra -Werror \
    -Iinclude -Isrc -Ilib/core -I"$d" test_host/guard/scenario.cpp -o "$d/guard" "$@"
"$d/guard"
