#!/usr/bin/env bash
# Host-only: exercise the exact sleep decisions and deep sleep preparation.
set -euo pipefail
cd "$(dirname "$0")/../.."
d="$(mktemp -d)"
trap 'rm -f "$d/handlers.inc" "$d/ina.inc" "$d/idle.inc" "$d/nap.inc" "$d/test"; rmdir "$d"' EXIT
sed -n '/^bool shortNap(/,/^}/p' src/main.cpp > "$d/nap.inc"
sed -n '/^bool inputsReleased() {/,/^}/p; /^campsleep::Action sleepAction(/,/^}/p; /^void goToSleep(/,/^}/p' src/main.cpp > "$d/handlers.inc"
sed -n '/^uint32_t accelIntervalMs()/,/^}/p; /^uint32_t backgroundWaitMs()/,/^}/p' src/main.cpp >> "$d/handlers.inc"
sed -n '/^bool campAveraging(/,/^}/p' src/sensors.cpp > "$d/ina.inc"
sed -n '/^  const auto sleep = sleepAction(millis());/,$p' src/main.cpp > "$d/idle.inc"
for case in test_host/sleep/*_test.cpp; do
  "${CXX:-g++}" -std=gnu++17 -Wall -Wextra -Werror -Ilib/core -Isrc -Iinclude -I"$d" \
    -O1 "$case" lib/core/logic.cpp -o "$d/test" "$@"
  "$d/test"
done
