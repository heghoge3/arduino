#!/usr/bin/env bash
# Real firmware paths, a typed in-memory Preferences store and no hardware.
set -euo pipefail
cd "$(dirname "$0")/../.."
d="$(mktemp -d)"
trap 'rm -f "$d/test" "$d"/*.inc; rmdir "$d"' EXIT
sed -n '/^void loadSettings() {/,/^}/p' src/main.cpp > "$d/load.inc"
test -s "$d/load.inc"
sed -n '
  /^bool saveTimeZone(/,/^}/p
  /^bool saveDebugSetting(/,/^}/p
' src/main.cpp > "$d/save.inc"
sed -n '
  /^    case proto::CMD_SET_TIME: {/,/^    }/p
  /^    case proto::CMD_TEMP_OFFSET:/,/^      break;$/p
  /^    case proto::CMD_SET_RADIO:/,/^      break;$/p
  /^    case proto::CMD_SET_DEBUG:/,/^      break;$/p
' src/main.cpp > "$d/single.inc"
test -s "$d/single.inc"
sed -n '
  /^    case proto::CMD_SET_GPS_MODE:/,/^      break;$/p
  /^    case proto::CMD_SET_INTERVALS:/,/^      break;$/p
  /^    case proto::CMD_CALIB_ALT:/,/^      break;$/p
  /^    case proto::CMD_PDR_SETTINGS:/,/^      break;$/p
' src/main.cpp > "$d/group.inc"
test -s "$d/group.inc"
sed -n '/^    case proto::CMD_SET_STRIDE:/,/^      break;$/p' src/main.cpp > "$d/stride.inc"
test -s "$d/stride.inc"
sed -n '/^bool saveCalibration(/,/^}/p' src/main.cpp > "$d/altitude.inc"
test -s "$d/altitude.inc"
sed -n '
  /^bool saveLifecycle(/,/^}/p
  /^bool readLegacyHike(/,/^}/p
  /^void loadLifecycle(/,/^}/p
' src/main.cpp > "$d/life.inc"
test -s "$d/life.inc"
sed -n '
  /^bool targetPrepared(/,/^}/p
  /^void newHike(/,/^}/p
  /^uint8_t commitMeasurementRecording(/,/^}/p
  /^uint8_t commitHike(/,/^}/p
' src/main.cpp > "$d/actions.inc"
test -s "$d/actions.inc"
sed -n '/^bool coldStartPaused(/,/^}/p' src/main.cpp > "$d/pause.inc"
sed -n '/^  const bool bootPaused=/p' src/main.cpp > "$d/decide.inc"
test -s "$d/decide.inc"
sed -n '
  /^void saveLoadProfile(/,/^}/p
  /^struct EnergyCheckpoint /p
  /^struct AltitudeCheckpoint /p
  /^bool saveAltitudeCheckpoint(/,/^}/p
  /^void saveRecordCheckpoint(/,/^}/p
' src/main.cpp > "$d/checkpoint.inc"
sed -n '/^    static uint8_t sinceSave = 0;/,/^  }$/p' src/main.cpp | sed '$d' > "$d/record.inc"
test -s "$d/checkpoint.inc"
test -s "$d/record.inc"
for case in test_host/settings/*_test.cpp; do
  extra=()
  if [[ "$case" == */checkpoint_test.cpp ]]; then extra=(lib/core/altitude_filter.cpp); fi
  "${CXX:-g++}" -std=gnu++17 -Wall -Wextra -Werror -Itest_host/settings -Iinclude -Isrc -Ilib/core \
    -I"$d" -O1 "$case" lib/core/{logic,proto,hike_navigation,spoof,walk_distance}.cpp "${extra[@]}" -o "$d/test" "$@"
  "$d/test"
done
