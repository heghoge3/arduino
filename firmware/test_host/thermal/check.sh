#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
d="$(mktemp -d)"
trap 'rm -f "$d/read-env.inc" "$d/thermal"; rmdir "$d"' EXIT
sed -n '/^Env readEnv() {/,/^}/p' src/sensors.cpp > "$d/read-env.inc"
for k in 0.0f 0.12f; do
  "${CXX:-g++}" -std=gnu++17 -Wall -Wextra -DV2_SLIDER_BENCH=1 -DTHERMAL_K="$k" \
    -Iinclude -Isrc -Ilib/core -I"$d" test_host/thermal/thermal.cpp -o "$d/thermal" "$@"
  "$d/thermal"
done
