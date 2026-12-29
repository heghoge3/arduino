#!/usr/bin/env bash
# Decode the command and exercise the real SET_TIME arm without touching a clock.
set -euo pipefail
cd "$(dirname "$0")/../.."
d="$(mktemp -d)"
trap 'rm -f "$d/set_time.inc" "$d/set_time"; rmdir "$d"' EXIT
sed -n '/^    case proto::CMD_SET_TIME: {/,/^    }/p' src/main.cpp > "$d/set_time.inc"
test -s "$d/set_time.inc"
for width in -DSIMULATE_ESP32_TIME32 -USIMULATE_ESP32_TIME32; do
"${CXX:-g++}" "$width" -std=gnu++17 -Wall -Wextra -Werror -Ilib/core -I"$d" \
  test_host/rtc/set_time_test.cpp lib/core/proto.cpp -o "$d/set_time" "$@"
"$d/set_time"
done
