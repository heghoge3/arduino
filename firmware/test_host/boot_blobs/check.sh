#!/usr/bin/env bash
set -eu
cd "$(dirname "$0")/../.."
d="$(mktemp -d)"
trap 'rm -f "$d/check" "$d/nvs.h" "$d/Preferences.h"; rmdir "$d"' EXIT
: > "$d/nvs.h"
: > "$d/Preferences.h"
"${CXX:-g++}" -Wall -Wextra -Werror -std=gnu++17 -fsanitize=undefined -fno-sanitize-recover=all \
  -I"$d" -Isrc -Ilib/core test_host/boot_blobs/check.cpp lib/core/hike_navigation.cpp -ffunction-sections -Wl,--gc-sections -o "$d/check" "$@"
"$d/check"
