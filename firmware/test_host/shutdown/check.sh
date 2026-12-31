#!/usr/bin/env bash
# Host-only. OFF servicing uses the real Slider state machine with failing persistence calls.
set -euo pipefail
cd "$(dirname "$0")/../.."
d="$(mktemp -d)"
trap 'rm -f "$d/slider.inc" "$d/test"; rmdir "$d"' EXIT
sed -n '/^void startSlider(/,/^}/p; /^bool serviceSliderOff(/,/^}/p' src/main.cpp > "$d/slider.inc"
test -s "$d/slider.inc"
"${CXX:-g++}" -std=gnu++17 -Wall -Wextra -Werror -Ilib/core -I"$d" \
  test_host/shutdown/shutdown_test.cpp -o "$d/test" "$@"
"$d/test"
