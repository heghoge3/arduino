#!/usr/bin/env bash
# Run the production register I/O and active/sleep measurement paths on a mock INA219.
set -euo pipefail
cd "$(dirname "$0")/../.."
d="$(mktemp -d)"
trap 'rm -f "$d/ina.inc" "$d/test"; rmdir "$d"' EXIT
sed -n '
  /^#ifndef FAKE_SENSORS  .*INA219 active/,/^#endif/p
  /^bool campAveraging(/,/^}/p
  /^bool triggerSleepPower(/,/^}/p
  /^float readSleepMa(/,/^}/p
  /^Power readPower(/,/^}/p
' src/sensors.cpp > "$d/ina.inc"
"${CXX:-g++}" -std=gnu++17 -Wall -Wextra -Werror -O2 -Isrc -Ilib/core -I"$d" \
  test_host/ina/frames.cpp -o "$d/test" "$@"
"$d/test"
