#!/usr/bin/env bash
# Real INFO, MTU gate and codec, with in-memory sensors and transport.
set -euo pipefail
cd "$(dirname "$0")/../.."
d="$(mktemp -d)"
trap 'rm -f "$d/mtu.inc" "$d/info.inc" "$d/check"; rmdir "$d"' EXIT
sed -n '/^bool canSendOptions() {/,/^}/p' src/radio.cpp > "$d/mtu.inc"
sed -n '/^void sendInfo(bool requestOptions/,/^}/p' src/main.cpp > "$d/info.inc"
"${CXX:-g++}" -std=gnu++17 -Wall -Wextra -Werror -Ilib/core -I"$d" \
    test_host/read_options/test.cpp lib/core/proto.cpp -o "$d/check" "$@"
"$d/check"
