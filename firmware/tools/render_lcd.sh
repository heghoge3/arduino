#!/usr/bin/env bash
# Host-only capture of the real V2 LCD code with synthetic hike data.
# Prerequisites: pio run -e s3, GCC/G++, ImageMagick convert.
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
src="$root/.pio/libdeps/s3/U8g2/src"
out="$root/.pio/lcd-preview"
reference="$root/../docs/night-lcd-decimals.png"
if [[ ! -f "$src/U8g2lib.h" ]]; then
  echo "Run pio run -e s3 first to fetch the project's U8g2 dependency." >&2
  exit 1
fi
mkdir -p "$out"
cd "$out"
flags=(-ffunction-sections -fdata-sections -O1 -DV2_SLIDER_BENCH=1
       "-I$root/src" "-I$root/include" "-I$root/lib/core" "-I$src")
objects=()
for unit in u8g2_{box,buffer,circle,d_memory,d_setup,font,fonts,hvline,intersection,line,ll_hvline,polygon,setup} \
            u8x8_{8x8,byte,cad,gpio,d_st7567,display,setup,string}; do
  gcc "${flags[@]}" -c "$src/clib/$unit.c" -o "$unit.o"
  objects+=("$unit.o")
done
g++ -std=gnu++17 "${flags[@]}" -Wl,--gc-sections "$root/tools/lcd_frames.cpp" \
    "${objects[@]}" "$root"/lib/core/{logic,spoof,steps,walk_distance,hike_navigation,body_navigation,geomagnetic,sun}.cpp \
    -o capture
./capture > night-lcd.pgm
convert night-lcd.pgm -strip night-lcd.png
echo "$out/night-lcd.png"
if [[ "$#" -gt 0 && "$1" == "--check" ]]; then
  convert "$reference" -depth 8 gray:- > expected.gray
  convert night-lcd.pgm -depth 8 gray:- | cmp - expected.gray
  echo "All 30 simulated LCD frames match."
fi
