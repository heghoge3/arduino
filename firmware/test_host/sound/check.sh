#!/usr/bin/env bash
# Real sound dispatch and BLE cases with deterministic RTOS and output stubs.
set -euo pipefail
cd "$(dirname "$0")/../.."
d="$(mktemp -d)"
trap 'rm -f "$d/sound.inc" "$d/commands.inc" "$d/test"; rmdir "$d"' EXIT
sed -n '/^namespace ui {/,$p' src/sound.cpp > "$d/sound.inc"
sed -n '/^    case proto::CMD_FIND:/,/^    case proto::CMD_SET_INTERVALS:/{
  /^    case proto::CMD_SET_INTERVALS:/!p
}' src/main.cpp > "$d/commands.inc"
grep -q 'case proto::CMD_ACHIEVEMENT:' "$d/commands.inc"
for active in 0 1; do
  "${CXX:-g++}" -std=gnu++17 -Wall -Wextra -Werror -O1 -DV2_SLIDER_BENCH=1 \
    -DBUZZER_ACTIVE="$active" -Iinclude -Isrc -Ilib/core -I"$d" \
    test_host/sound/commands.cpp -o "$d/test" "$@"
  for failure in 0 1 2 3; do
    if [[ "$failure" == 3 && "$active" == 1 ]]; then continue; fi
    for mode in 0 1 2; do "$d/test" "$failure" "$mode"; done
  done
done
echo "PASS: both buzzers, three policies, task, mutex and PWM failures, alarms, cooldown"
