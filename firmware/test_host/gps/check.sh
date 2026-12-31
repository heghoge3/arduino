#!/usr/bin/env bash
# Build the actual GPS tick, recording and pause paths with a host UART and fake SD.
set -euo pipefail
cd "$(dirname "$0")/../.."
d="$(mktemp -d)"
trap 'rm -f "$d/diagnostic.inc" "$d/start-command.inc" "$d/tick.inc" "$d/gps"; rmdir "$d"' EXIT
sed -n '/^    case proto::CMD_SET_START:/,/^      break;$/p' src/main.cpp > "$d/start-command.inc"
test -s "$d/start-command.inc"
sed -n '/^    } else if (!strcmp(line, "gps on")) {/,/^    } else if (!strcmp(line, "gps echo")) {/p' src/main.cpp | sed '$d' > "$d/diagnostic.inc"
test -s "$d/diagnostic.inc"
sed -n '
  /^int16_t s16(/,/^int32_t c7(/p
  /^proto::Status makeStatus() {/,/^}/p
  /^void limitRecordingDeadlines() {/,/^}/p
  /^void updateAltitude(/,/^}/p
  /^void onFix() {/,/^}/p
  /^void flushCamp() {/,/^}/p
  /^proto::Point makeTrackPoint(/,/^}/p
  /^void publishTrackPoint(/,/^}/p
  /^void logPoint(.* {/,/^}/p
  /^uint8_t commitStart(/,/^}/p
  /^void resumeRecording(.* {/,/^}/p
  /^uint8_t commitMeasurementRecording(.* {/,/^}/p
  /^void applyGpsPower(.* {/,/^}/p
  /^void readEnvAndPower(/,/^}/p
  /^looptiming::Window g_loopTiming;/,/^}/p
  /^void secondTick(.* {/,/^}/p
' src/main.cpp > "$d/tick.inc"
"${CXX:-g++}" -std=gnu++17 -Wall -Wextra -Wno-format -Wno-sign-compare \
  -Itest_host/gps -Itest_host/storage -Itest_host -Iinclude -Isrc -Ilib/core -I"$d" \
  -O1 -ffunction-sections -fdata-sections -Wl,--gc-sections \
  test_host/gps/recovery.cpp src/{gps,storage}.cpp \
  lib/core/{logic,spoof,nmea,proto,walk_distance,hike_files,blacklist_defaults,altitude_filter}.cpp \
  -o "$d/gps" "$@"
"$d/gps"
