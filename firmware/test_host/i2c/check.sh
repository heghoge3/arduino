#!/usr/bin/env bash
# Run the actual HAL wrappers and cooperative recovery with a synthetic
# single-master bus. No ESP32 or serial port required.
set -euo pipefail
cd "$(dirname "$0")/../.."
d="$(mktemp -d)"
trap 'rm -rf -- "$d"' EXIT
mkdir "$d/driver" "$d/soc"
touch "$d/Arduino.h" "$d/Wire.h" "$d/esp32-hal-i2c.h" "$d/driver/gpio.h" \
      "$d/esp_rom_gpio.h" "$d/soc/gpio_sig_map.h"
sed -n '/^void checkSensorBus() {/,/^void secondTick(/{ /^void secondTick(/!p; }' src/main.cpp > "$d/service.inc"
"${CXX:-g++}" -std=gnu++11 -Wall -Wextra -Werror -I"$d" -Isrc -Iinclude -Ilib/core \
  test_host/i2c/scenario.cpp -o "$d/check"
"$d/check"
