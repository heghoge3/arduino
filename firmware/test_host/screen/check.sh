#!/usr/bin/env bash
# Real input handling and LCD pixels, no GPIO or display writes.
set -euo pipefail
cd "$(dirname "$0")/../.."
d="$(mktemp -d)"
trap 'rm -f "$d/ui.inc" "$d/record.inc" "$d/test"; rmdir "$d"' EXIT
[[ -f .pio/lcd-preview/u8g2_box.o ]] || bash tools/render_lcd.sh
sed -n '/^    case proto::CMD_RECORD:/,/^    case proto::CMD_MARK:/{
  /^    case proto::CMD_MARK:/!p
}' src/main.cpp > "$d/record.inc"
test -s "$d/record.inc"
sed -n '/^lcdpower::Controller<LcdBackend> displayPower/,$p' src/ui.cpp > "$d/ui.inc"
test -s "$d/ui.inc"
"${CXX:-g++}" -std=gnu++17 -ffunction-sections -fdata-sections -Wall -Wextra -Wno-format \
  -Wno-sign-compare -O1 -DV2_SLIDER_BENCH=1 -Isrc -Iinclude -Ilib/core \
  -I.pio/libdeps/s3/U8g2/src -I"$d" -Wl,--gc-sections test_host/screen/display.cpp \
  .pio/lcd-preview/*.o lib/core/{logic,spoof,steps,walk_distance,hike_navigation,body_navigation,geomagnetic,sun}.cpp \
  -o "$d/test" "$@"
"$d/test"
