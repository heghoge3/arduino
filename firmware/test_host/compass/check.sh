#!/usr/bin/env bash
# Real compass code, simulated QMC, MPU, time and a typed NVS.
set -euo pipefail
cd "$(dirname "$0")/../.."
d="$(mktemp -d)"
trap 'rm -f "$d/test" "$d"/*.o "$d"/*.inc; rmdir "$d"' EXIT
sed -n '/^inline float bodyHeading(/,/^}/p' src/navigation_lcd.h > "$d/body.inc"
sed -n '/^void rescan() {/,/^}/p' src/sensors.cpp > "$d/rescan.inc"
test -s "$d/body.inc"
test -s "$d/rescan.inc"
compiler=("${CXX:-g++}" -std=gnu++17 -Wall -Wextra -Werror -Itest_host/compass -Iinclude -Isrc -Ilib/core -I"$d" -O1 "$@")
for unit in src/compass_usb.cpp lib/core/{compass,qmc5883p,geomagnetic}.cpp; do
  "${compiler[@]}" -c "$unit" -o "$d/${unit##*/}.o"
done
for test in test_host/compass/*_test.cpp; do
  "${compiler[@]}" "$test" "$d"/*.o -o "$d/test"
  "$d/test"
done
