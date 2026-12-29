#!/usr/bin/env bash
# Run the actual I2C axis read and conversion on a host byte stream.
set -euo pipefail
cd "$(dirname "$0")/../.."
d="$(mktemp -d)"
trap 'rm -f "$d/axes.inc" "$d/accel.inc" "$d/accel"; rmdir "$d"' EXIT
sed -n '/^  bool select(uint8_t reg,/,/^  }$/p; /^  bool axes(mpu::Axes\& a)/,/^  }$/p' src/sensors.cpp > "$d/axes.inc"
sed -n '/^bool readAccel(/,/^}/p' src/sensors.cpp > "$d/accel.inc"
"${CXX:-g++}" -std=gnu++17 -Wall -Wextra -Iinclude -Ilib/core -I"$d" \
  test_host/accel/frames.cpp lib/core/{steps,logic}.cpp -o "$d/accel" "$@"
"$d/accel"
