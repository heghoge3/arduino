#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
d="$(mktemp -d)"
trap 'rm -f "$d/command.inc" "$d/calibrate.inc" "$d/load.inc" "$d/altitude.inc" "$d/calibration"; rmdir "$d"' EXIT
sed -n '/^bool saveCalibration(/,/^}/p' src/main.cpp > "$d/altitude.inc"
sed -n '/^    case proto::CMD_CALIB_ALT:/,/^      break;$/p' src/main.cpp > "$d/command.inc"
sed -n '/^  auto&& optional=g_prefs.optionalBlobs()/p; /^  S.seaLevelHpa = settingstore/,/^  S.debug = g_prefs/{/S.debug = g_prefs/!p;}' src/main.cpp > "$d/load.inc"
sed -n '/^\(void\|bool\) calibrateAltitude(/,/^}/p' src/sensors.cpp > "$d/calibrate.inc"
"${CXX:-g++}" -std=gnu++17 -Wall -Wextra -DV2_SLIDER_BENCH=1 -Iinclude -Isrc -Ilib/core -I"$d" \
  test_host/altitude/calibration.cpp -o "$d/calibration" "$@"
"$d/calibration"
