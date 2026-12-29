#!/usr/bin/env bash
# Production register writes and selective reads, no Wire hardware.
set -euo pipefail
cd "$(dirname "$0")/../.."
d="$(mktemp -d)"
trap 'rm -f "$d/arm.inc" "$d/read.inc" "$d/test"; rmdir "$d"' EXIT
sed -n '/^  bool select(uint8_t/,/^  bool reg(uint8_t/p' src/sensors.cpp > "$d/read.inc"
sed -n -E '
  /^uint8_t readReg\(/,/^}/p
  /^(void|bool) writeReg\(/,/^}/p
  /^(void|bool) mpuInit\(/,/^}/p
  /^bool armMotion\(/,/^}/p
' src/sensors.cpp > "$d/arm.inc"
"${CXX:-g++}" -std=gnu++17 -Wall -Wextra -Werror -I"$d" -O1 test_host/motion_wake/bus.cpp -o "$d/test" "$@"
"$d/test"
